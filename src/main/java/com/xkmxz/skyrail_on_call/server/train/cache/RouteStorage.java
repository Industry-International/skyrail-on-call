package com.xkmxz.skyrail_on_call.server.train.cache;

import com.google.gson.Gson;
import com.mojang.logging.LogUtils;
import com.xkmxz.skyrail_on_call.config.CacheDirectories;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.zip.CRC32;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/** 工作线程只接收隔离后的数据，文件名和内容同时校验世界、维度、版本及业务键。 */
public final class RouteStorage {
    public record FileKey(Path directory, String identity) {
        Path file() {
            return directory.resolve(hash(identity) + ".route");
        }
    }

    private static final int MAX_BYTES = 4 * 1024 * 1024;
    private static final Gson JSON = new Gson();
    private final ThreadPoolExecutor worker = new ThreadPoolExecutor(1, 1, 30, TimeUnit.SECONDS,
        new ArrayBlockingQueue<>(32), Thread.ofPlatform().daemon().name("Skyrail route cache").factory());
    private final AtomicLong writes = new AtomicLong();
    private final AtomicLong errors = new AtomicLong();
    private final Map<Path, Integer> writesByDirectory = new HashMap<>();
    private long dropped;
    private String world;
    private Path root;
    private volatile boolean closed;
    private volatile boolean warmupPaused;

    public void pauseWarmup(boolean paused) {
        warmupPaused = paused;
    }

    public boolean busy() {
        return worker.getActiveCount() > 0 || !worker.getQueue().isEmpty();
    }

    private static String hash(String key) {
        return UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8)).toString();
    }

    private static String segment(String name) {
        String safe = name.replaceAll("[^\\p{L}0-9_.-]", "_");
        return safe.substring(0, Math.min(24, safe.length())) + "_" + hash(name).substring(0, 12);
    }

    void bind(UUID id, String folder) {
        world = id + "/" + folder;
        root = CacheDirectories.routes().resolve(segment(folder) + "_" + id);
    }

    public FileKey key(String dimension, String request) {
        if (root == null || closed) return null;
        return new FileKey(root.resolve(segment(dimension)).resolve("v1"), world + "\n" + dimension + "\n" + request);
    }

    public <T> CompletableFuture<Map<String, T>> recentGeometry(String dimension, Class<T> type) {
        var prefix = key(dimension, "geometry/");
        if (prefix == null) return CompletableFuture.completedFuture(Map.of());
        try {
            return CompletableFuture.supplyAsync(() -> {
                var results = new HashMap<String, T>();
                var directory = prefix.directory.resolve("geometry");
                if (!Files.isDirectory(directory)) return results;
                try (var files = Files.newDirectoryStream(directory, "*.route")) {
                    record Recent(Path path, long time) {}
                    var paths = new java.util.ArrayList<Recent>();
                    for (var path : files) {
                        if (closed || warmupPaused || !worker.getQueue().isEmpty()) return results;
                        if (Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))
                            paths.add(new Recent(path, Files.getLastModifiedTime(path).toMillis()));
                    }
                    paths.sort(Comparator.comparingLong(Recent::time).reversed());
                    for (var recent : paths.subList(0, Math.min(paths.size(), 16))) {
                        if (closed || warmupPaused || !worker.getQueue().isEmpty()) break;
                        var path = recent.path();
                        try (var in = new DataInputStream(new GZIPInputStream(Files.newInputStream(path)))) {
                            String identity = in.readUTF();
                            var file = new FileKey(directory, identity);
                            if (!identity.startsWith(prefix.identity) || !file.file().equals(path)) continue;
                            var value = load(file, type);
                            if (value != null) results.put(identity, value);
                        } catch (IOException failure) {
                            failed(path, failure);
                        }
                    }
                } catch (IOException | RuntimeException failure) {
                    failed(directory, failure);
                }
                return results;
            }, worker);
        } catch (RejectedExecutionException full) {
            dropped++;
            return CompletableFuture.completedFuture(Map.of());
        }
    }

    public <T> CompletableFuture<T> read(FileKey key, Class<T> type) {
        if (key == null || closed) return CompletableFuture.completedFuture(null);
        try {
            return CompletableFuture.supplyAsync(() -> load(key, type), worker);
        } catch (RejectedExecutionException full) {
            dropped++;
            return CompletableFuture.completedFuture(null);
        }
    }

    private <T> T load(FileKey key, Class<T> type) {
        Path file = key.file();
        try {
            if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) > MAX_BYTES) return null;
            try (var in = new DataInputStream(new GZIPInputStream(new BufferedInputStream(Files.newInputStream(file))))) {
                if (!key.identity.equals(in.readUTF())) return null;
                long expected = in.readLong();
                byte[] bytes = in.readNBytes(MAX_BYTES + 1);
                var crc = new CRC32();
                crc.update(bytes);
                if (bytes.length > MAX_BYTES || crc.getValue() != expected) throw new IOException("Invalid route data");
                return JSON.fromJson(new String(bytes, StandardCharsets.UTF_8), type);
            }
        } catch (IOException | RuntimeException failure) {
            failed(file, failure);
            return null;
        }
    }

    public void write(FileKey key, Object snapshot) {
        if (key == null || closed) return;
        try {
            worker.execute(() -> save(key, snapshot));
        } catch (RejectedExecutionException full) {
            dropped++;
        }
    }

    private void save(FileKey key, Object snapshot) {
        Path file = key.file();
        try {
            byte[] bytes = JSON.toJson(snapshot).getBytes(StandardCharsets.UTF_8);
            if (bytes.length > MAX_BYTES) return;
            Files.createDirectories(key.directory);
            var temp = Files.createTempFile(key.directory, "route-", ".tmp");
            try {
                var crc = new CRC32();
                crc.update(bytes);
                try (var out = new DataOutputStream(new GZIPOutputStream(new BufferedOutputStream(Files.newOutputStream(temp))))) {
                    out.writeUTF(key.identity);
                    out.writeLong(crc.getValue());
                    out.write(bytes);
                }
                if (closed) return;
                Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                writes.incrementAndGet();
                if (writesByDirectory.merge(key.directory, 1, Integer::sum) % 16 == 1) trim(key.directory);
            } finally {
                Files.deleteIfExists(temp);
            }
        } catch (IOException | RuntimeException failure) {
            failed(file, failure);
        }
    }

    private static void trim(Path directory) throws IOException {
        record Stored(Path path, long time, long bytes) {}
        var files = new java.util.ArrayList<Stored>();
        try (var stream = Files.newDirectoryStream(directory, "*.route")) {
            for (var path : stream) {
                if (Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
                    files.add(new Stored(path, Files.getLastModifiedTime(path).toMillis(), Files.size(path)));
                }
            }
        }
        files.sort(Comparator.comparingLong(Stored::time).reversed());
        long bytes = 0;
        for (int i = 0; i < files.size(); i++) {
            var file = files.get(i);
            bytes += file.bytes;
            if (i >= 2048 || bytes > 256L * 1024 * 1024) Files.deleteIfExists(file.path);
        }
    }

    private void failed(Path path, Exception failure) {
        errors.incrementAndGet();
        LogUtils.getLogger().debug("Route cache I/O failed for {}", path, failure);
    }

    String describe() {
        return "路线磁盘 queued=" + worker.getQueue().size() + " writes=" + writes + " errors=" + errors + " dropped=" + dropped;
    }

    public void close() {
        worker.shutdown();
        try {
            worker.awaitTermination(2, TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } finally {
            closed = true;
            worker.shutdownNow();
        }
    }
}
