package com.xkmxz.skyrail_on_call.server.train.cache;

import com.xkmxz.skyrail_on_call.cache.CacheFiles;
import com.google.gson.Gson;
import com.mojang.logging.LogUtils;
import com.xkmxz.skyrail_on_call.config.CacheDirectories;
import com.xkmxz.skyrail_on_call.server.train.cache.CacheIoScheduler.Priority;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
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
    private final CacheIoScheduler scheduler;
    public enum Source {
        REROUTE("reroute", Priority.REROUTE), CALL("call", Priority.READ),
        WARMUP("warm", Priority.WARMUP), HISTORY("history", Priority.WARMUP), GEOMETRY("geometry", Priority.GEOMETRY);

        final String key;
        final Priority priority;

        Source(String key, Priority priority) {
            this.key = key;
            this.priority = priority;
        }
    }

    private final long[] hits = new long[Source.values().length];
    private final long[] misses = new long[Source.values().length];
    private final AtomicLong expired = new AtomicLong();
    private final DiskMaintenance maintenance;
    private final CacheSession session;

    RouteStorage(CacheIoScheduler scheduler, DiskMaintenance maintenance, CacheSession session) {
        this.scheduler = scheduler;
        this.maintenance = maintenance;
        this.session = session;
    }

    synchronized void metrics(Map<String, Long> values) {
        for (var source : Source.values()) {
            values.put(source.key + "Hits", hits[source.ordinal()]);
            values.put(source.key + "Misses", misses[source.ordinal()]);
        }
        values.put("diskHits", hits[Source.CALL.ordinal()] + hits[Source.REROUTE.ordinal()]);
        values.put("diskMisses", misses[Source.CALL.ordinal()] + misses[Source.REROUTE.ordinal()]);
        values.put("saved", writes.get());
        values.put("errors", errors.get());
        values.put("expired", expired.get());
        values.put("merged", merged);
    }

    private final AtomicLong writes = new AtomicLong();
    private final AtomicLong errors = new AtomicLong();
    private record ReadKey(FileKey file, Class<?> type) {}
    private final Map<ReadKey, ReadJob<?>> reads = new HashMap<>();
    private final Map<FileKey, WriteJob> pendingWrites = new HashMap<>();
    private long merged;
    private String world;
    private Path root;
    public void allowBackground(boolean maintenanceOnly) {
        maintenance.allowBackground(maintenanceOnly);
    }

    public void allowCarriageWrites() {
        maintenance.allowCarriageWrites();
    }

    public boolean busy() {
        return scheduler.foregroundBusy();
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
        if (root == null || !session.active() || maintenance.routesDisabled()) return null;
        return new FileKey(root.resolve(segment(dimension)).resolve("v1"), world + "\n" + dimension + "\n" + request);
    }

    public synchronized <T> CompletableFuture<Map<String, T>> recentGeometry(String dimension, Class<T> type) {
        var prefix = key(dimension, "geometry/");
        if (prefix == null) return CompletableFuture.completedFuture(Map.of());
        var directory = prefix.directory.resolve("geometry");
        return maintenance.recent(directory, (path, loaded) -> {
            if (CacheFiles.busy(path)) return;
            try (var in = new DataInputStream(new GZIPInputStream(Files.newInputStream(path)))) {
                String identity = in.readUTF();
                var file = new FileKey(directory, identity);
                if (!identity.startsWith(prefix.identity) || !file.file().equals(path)) return;
                var value = load(file, type, Source.GEOMETRY);
                if (value != null) loaded.put(identity, value);
            } catch (IOException failure) {
                failed(path, failure);
            }
        });
    }

    private final class ReadJob<T> implements CacheIoScheduler.Job {
        final ReadKey key;
        final Class<T> type;
        final CompletableFuture<T> result = new CompletableFuture<>();

        Source source;

        ReadJob(FileKey file, Class<T> type, Source source) {
            this.source = source;
            key = new ReadKey(file, type);
            this.type = type;
        }

        @Override
        public boolean runBatch() {
            Source started;
            synchronized (RouteStorage.this) {
                started = source;
            }
            finish(load(key.file, type, started));
            return true;
        }

        private void finish(T value) {
            synchronized (RouteStorage.this) {
                reads.remove(key, this);
            }
            result.complete(session.active() ? value : null);
        }

        @Override
        public void cancel() {
            finish(null);
        }
    }

    public synchronized <T> CompletableFuture<T> read(FileKey file, Class<T> type, Source source) {
        if (file == null || !session.active() || maintenance.routesDisabled()) return CompletableFuture.completedFuture(null);
        maintenance.observe(file.directory);
        var write = pendingWrites.get(file);
        if (write != null && type.isInstance(write.snapshot)) {
            return CompletableFuture.completedFuture(type.cast(write.snapshot));
        }
        var existing = reads.get(new ReadKey(file, type));
        if (existing != null) {
            merged++;
            if (source.priority.compareTo(existing.source.priority) < 0) {
                existing.source = source;
                scheduler.promote(existing, source.priority);
            }
            return existing.result.thenApply(type::cast);
        }
        var job = new ReadJob<>(file, type, source);
        reads.put(job.key, job);
        if (!scheduler.submit(source.priority, job)) job.cancel();
        return job.result.copy();
    }

    private <T> T load(FileKey key, Class<T> type, Source source) {
        var result = decode(key, type);
        synchronized (this) {
            if (result == null) misses[source.ordinal()]++;
            else hits[source.ordinal()]++;
        }
        return result;
    }

    private <T> T decode(FileKey key, Class<T> type) {
        Path file = key.file();
        if (CacheFiles.busy(file)) return null;
        try {
            if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) > MAX_BYTES) return null;
            if (maintenance.expired(Files.getLastModifiedTime(file).toMillis())) {
                expired.incrementAndGet();
                return null;
            }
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

    public void write(FileKey file, Object snapshot) {
        write(file, snapshot, false);
    }

    public synchronized boolean write(FileKey file, Object snapshot, boolean warmup) {
        if (file == null || !session.active() || maintenance.routesDisabled()) return false;
        maintenance.observe(file.directory);
        var previous = pendingWrites.get(file);
        if (previous != null && !previous.started) {
            previous.snapshot = snapshot;
            if (!warmup) scheduler.promote(previous, Priority.WRITE);
            return true;
        }
        var job = new WriteJob(file, snapshot);
        if (!scheduler.submit(warmup ? Priority.WARMUP : Priority.WRITE, job)) return false;
        // 已提交的读取仍服务原调用方，新请求只能看到本次写入或之后的版本。
        reads.remove(new ReadKey(file, snapshot.getClass()));
        pendingWrites.put(file, job);
        return true;
    }

    private final class WriteJob implements CacheIoScheduler.Job {
        final FileKey file;
        Object snapshot;
        boolean started;

        WriteJob(FileKey file, Object snapshot) {
            this.file = file;
            this.snapshot = snapshot;
        }

        @Override
        public boolean runBatch() {
            synchronized (RouteStorage.this) {
                started = true;
            }
            save(file, snapshot);
            cancel();
            return true;
        }

        @Override
        public void cancel() {
            synchronized (RouteStorage.this) {
                pendingWrites.remove(file, this);
            }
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
                if (!session.publish(temp, file)) return;
                writes.incrementAndGet();
                maintenance.written(key.directory);
            } finally {
                Files.deleteIfExists(temp);
            }
        } catch (IOException | RuntimeException failure) {
            failed(file, failure);
        }
    }

    private void failed(Path path, Exception failure) {
        errors.incrementAndGet();
        LogUtils.getLogger().debug("Route cache I/O failed for {}", path, failure);
    }

    synchronized String describe() {
        return "路线磁盘 " + scheduler.describe() + " merged=" + merged + " writes=" + writes + " errors=" + errors;
    }
}
