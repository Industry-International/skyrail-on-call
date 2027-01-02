package com.xkmxz.skyrail_on_call.server.train.cache;

import com.google.gson.Gson;
import com.xkmxz.skyrail_on_call.config.Config.Performance;
import com.mojang.logging.LogUtils;
import com.xkmxz.skyrail_on_call.config.CacheDirectories;
import com.xkmxz.skyrail_on_call.server.train.cache.CacheIoScheduler.Priority;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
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
    private final AtomicLong removed = new AtomicLong();
    private final AtomicLong carRemoved = new AtomicLong();
    private volatile long limitBytes = 256L << 20;
    private volatile long lifetime;
    private volatile int carriageLimit = 256;
    private boolean trimmingCarriages;
    private boolean initialScan;
    private boolean carriageDirty;
    private final java.util.Set<Path> directories = new java.util.HashSet<>();
    private final java.util.Set<Path> unscanned = new java.util.LinkedHashSet<>();
    private final Map<Path, Long> routeSizes = new HashMap<>();
    private volatile long routeBytes = -1;
    private volatile long carriageBytes = -1;

    private final CacheIoScheduler carriageScheduler;

    RouteStorage(CacheIoScheduler scheduler, CacheIoScheduler carriageScheduler) {
        this.carriageScheduler = carriageScheduler;
        this.scheduler = scheduler;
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
        values.put("removed", removed.get());
        values.put("carRemoved", carRemoved.get());
        values.put("merged", merged);
        values.put("scanned", (long) routeSizes.size());
        values.put("directories", (long) directories.size());
        values.put("routeKiB", routeBytes >> 10);
        values.put("carKiB", carriageBytes >> 10);
    }

    // 仅磁盘线程调用，复用分批扫描和删除前的文件校验。
    void trimCarriages(Path directory) {
        if (trimmingCarriages) {
            carriageDirty = true;
            return;
        }
        carriageDirty = false;
        var job = new DirectoryJob<>(directory, null, null);
        job.carriages = true;
        trimmingCarriages = carriageScheduler.submit(Priority.MAINTENANCE, job);
    }

    private boolean expired(long time) {
        return lifetime > 0 && System.currentTimeMillis() - time >= lifetime;
    }
    private final AtomicLong writes = new AtomicLong();
    private final AtomicLong errors = new AtomicLong();
    private final Map<Path, Integer> writesByDirectory = new HashMap<>();
    private record ReadKey(FileKey file, Class<?> type) {}
    private final Map<ReadKey, ReadJob<?>> reads = new HashMap<>();
    private final Map<FileKey, WriteJob> pendingWrites = new HashMap<>();
    private long merged;
    private String world;
    private Path root;
    private volatile boolean closed;

    void beginTick() {
        scheduler.beginTick();
        carriageScheduler.beginTick();
        limitBytes = (long) Performance.DISK_MB.get() << 20;
        lifetime = Performance.DISK_DAYS.get() * 86_400_000L;
        carriageLimit = Performance.CARRIAGE_FILES.get();
    }

    private void observe(Path directory) {
        if (directories.add(directory)) unscanned.add(directory);
    }

    public synchronized void allowBackground(boolean maintenanceOnly) {
        if (!unscanned.isEmpty()) {
            var path = unscanned.iterator().next();
            if (scheduler.submit(Priority.MAINTENANCE, new DirectoryJob<>(path, null, null)))
                unscanned.remove(path);
        }
        scheduler.allowBackground(maintenanceOnly);
    }

    public void allowCarriageWrites() {
        if (!initialScan && carriageLimit > 0) {
            initialScan = carriageScheduler.submit(Priority.MAINTENANCE, () -> {
                trimCarriages(CacheDirectories.trains());
                return true;
            });
        }
        carriageScheduler.allowBackground(true);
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
        if (root == null || closed || limitBytes == 0) return null;
        return new FileKey(root.resolve(segment(dimension)).resolve("v1"), world + "\n" + dimension + "\n" + request);
    }

    public synchronized <T> CompletableFuture<Map<String, T>> recentGeometry(String dimension, Class<T> type) {
        var prefix = key(dimension, "geometry/");
        if (prefix == null) return CompletableFuture.completedFuture(Map.of());
        observe(prefix.directory.resolve("geometry"));
        var job = new DirectoryJob<>(prefix.directory.resolve("geometry"), prefix.identity, type);
        if (!scheduler.submit(Priority.GEOMETRY, job)) job.cancel();
        return job.result;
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
            result.complete(value);
        }

        @Override
        public void cancel() {
            finish(null);
        }
    }

    public synchronized <T> CompletableFuture<T> read(FileKey file, Class<T> type, Source source) {
        if (file == null || closed || limitBytes == 0) return CompletableFuture.completedFuture(null);
        observe(file.directory);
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
        try {
            if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) > MAX_BYTES) return null;
            if (expired(Files.getLastModifiedTime(file).toMillis())) {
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
        if (file == null || closed || limitBytes == 0) return false;
        observe(file.directory);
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
                if (closed) return;
                Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                writes.incrementAndGet();
                if (writesByDirectory.merge(key.directory, 1, Integer::sum) % 16 == 1) {
                    scheduler.submit(Priority.MAINTENANCE, new DirectoryJob<>(key.directory, null, null));
                }
            } finally {
                Files.deleteIfExists(temp);
            }
        } catch (IOException | RuntimeException failure) {
            failed(file, failure);
        }
    }

    private record Stored(Path path, long time, long bytes) {}

    /** 目录游标只在工作线程推进。预读每批解码一个文件，清理前重新确认文件未被替换。 */
    private final class DirectoryJob<T> implements CacheIoScheduler.Job {
        final Path directory;
        final String prefix;
        final Class<T> type;
        final CompletableFuture<Map<String, T>> result = new CompletableFuture<>();
        final Map<String, T> loaded = new HashMap<>();
        final List<Stored> files = new ArrayList<>();
        DirectoryStream<Path> stream;
        Iterator<Path> cursor;
        int index;
        long bytes;
        boolean carriages;

        DirectoryJob(Path directory, String prefix, Class<T> type) {
            this.directory = directory;
            this.prefix = prefix;
            this.type = type;
        }

        private void publishSize() {
            synchronized (RouteStorage.this) {
                long previous = routeSizes.getOrDefault(directory, 0L);
                routeSizes.put(directory, bytes);
                routeBytes = Math.max(0, routeBytes) + bytes - previous;
            }
        }

        @Override
        public boolean runBatch() throws IOException {
            if (cursor == null && prefix == null && Files.notExists(directory)) {
                if (carriages) {
                    carriageBytes = 0;
                    trimmingCarriages = false;
                } else publishSize();
                return true;
            }
            if (result.isCancelled() || (carriages ? carriageLimit == 0 : limitBytes == 0) || !Files.isDirectory(directory)) {
                cancel();
                return true;
            }
            if (cursor == null) {
                stream = Files.newDirectoryStream(directory, carriages ? "*.nbt" : "*.route");
                cursor = stream.iterator();
            }
            if (stream != null) {
                for (int i = 0; i < 64; i++) {
                    if ((carriages ? carriageScheduler : scheduler).yieldBackground()) return false;
                    if (!cursor.hasNext()) {
                        stream.close();
                        stream = null;
                        files.sort(Comparator.comparingLong(Stored::time).reversed());
                        return false;
                    }
                    var path = cursor.next();
                    if (carriages && !path.getFileName().toString().matches("[0-9a-f]{64}\\.nbt")) continue;
                    if (Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))
                        files.add(new Stored(path, Files.getLastModifiedTime(path).toMillis(), Files.size(path)));
                }
                return false;
            }
            if (prefix != null) {
                if (index < Math.min(16, files.size())) {
                    preload(files.get(index++).path);
                    return false;
                }
            } else {
                for (int i = 0; i < 64 && index < files.size(); i++) {
                    if ((carriages ? carriageScheduler : scheduler).yieldBackground()) return false;
                    var file = files.get(index++);
                    bytes += file.bytes;
                    boolean excess = carriages ? index > carriageLimit
                        : index > 2048 || bytes > limitBytes || expired(file.time);
                    if (excess
                        && Files.isRegularFile(file.path, LinkOption.NOFOLLOW_LINKS)
                        && Files.getLastModifiedTime(file.path).toMillis() == file.time
                        && Files.size(file.path) == file.bytes && Files.deleteIfExists(file.path)) {
                        bytes -= file.bytes;
                        if (carriages) carRemoved.incrementAndGet();
                        else removed.incrementAndGet();
                    }
                }
                if (index < files.size()) return false;
                if (carriages) {
                    carriageBytes = bytes;
                    trimmingCarriages = false;
                    if (carriageDirty) trimCarriages(directory);
                } else {
                    publishSize();
                }
            }
            result.complete(loaded);
            return true;
        }

        private void preload(Path path) {
            try (var in = new DataInputStream(new GZIPInputStream(Files.newInputStream(path)))) {
                String identity = in.readUTF();
                var file = new FileKey(directory, identity);
                if (!identity.startsWith(prefix) || !file.file().equals(path)) return;
                var value = load(file, type, Source.GEOMETRY);
                if (value != null) loaded.put(identity, value);
            } catch (IOException failure) {
                failed(path, failure);
            }
        }

        @Override
        public void cancel() {
            try {
                if (stream != null) stream.close();
            } catch (IOException failure) {
                failed(directory, failure);
            }
            if (carriages) trimmingCarriages = false;
            result.complete(loaded);
        }
    }

    private void failed(Path path, Exception failure) {
        errors.incrementAndGet();
        LogUtils.getLogger().debug("Route cache I/O failed for {}", path, failure);
    }

    synchronized String describe() {
        return "路线磁盘 " + scheduler.describe() + " merged=" + merged + " writes=" + writes + " errors=" + errors;
    }

    public void close() {
        scheduler.close();
        closed = true;
        carriageScheduler.close();
    }
}
