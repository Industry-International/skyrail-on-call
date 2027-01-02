package com.xkmxz.skyrail_on_call.server.train.cache;

import com.mojang.logging.LogUtils;
import com.xkmxz.skyrail_on_call.config.CacheDirectories;
import com.xkmxz.skyrail_on_call.config.Config.Performance;
import com.xkmxz.skyrail_on_call.server.train.cache.CacheIoScheduler.Priority;
import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiConsumer;

/** 每个服务端独立维护目录。游标和文件列表仅在所属磁盘线程推进。 */
final class DiskMaintenance {
    private final CacheIoScheduler scheduler;
    private final CacheSession session;
    private final AtomicLong removed = new AtomicLong();
    private final AtomicLong carRemoved = new AtomicLong();
    private volatile long limitBytes = 256L << 20;
    private volatile long lifetime;
    private volatile int carriageLimit = 256;
    private boolean trimmingCarriages;
    private boolean initialScan;
    private boolean carriageDirty;
    private final java.util.Set<Path> directories = new java.util.HashSet<>();
    private final List<Path> observed = new ArrayList<>();
    private int nextScan;
    private final Map<Path, Long> routeSizes = new HashMap<>();
    private volatile long routeBytes = -1;
    private volatile long carriageBytes = -1;

    private final CacheIoScheduler carriageScheduler;

    DiskMaintenance(CacheIoScheduler scheduler, CacheIoScheduler carriageScheduler, CacheSession session) {
        this.scheduler = scheduler;
        this.carriageScheduler = carriageScheduler;
        this.session = session;
    }

    synchronized void metrics(Map<String, Long> values) {
        values.put("removed", removed.get());
        values.put("carRemoved", carRemoved.get());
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
        var job = new DirectoryJob<>(directory, null);
        job.carriages = true;
        trimmingCarriages = carriageScheduler.submit(Priority.MAINTENANCE, job);
    }

    boolean expired(long time) {
        return lifetime > 0 && System.currentTimeMillis() - time >= lifetime;
    }

    private final Map<Path, Integer> writesByDirectory = new HashMap<>();

    void written(Path directory) {
        if (writesByDirectory.merge(directory, 1, Integer::sum) % 16 == 1)
            scheduler.submit(Priority.MAINTENANCE, new DirectoryJob<>(directory, null));
    }

    boolean routesDisabled() {
        return limitBytes <= 0;
    }

    synchronized void beginTick() {
        long bytes = (long) Performance.DISK_MB.get() << 20;
        long age = Performance.DISK_DAYS.get() * 86_400_000L;
        int cars = Performance.CARRIAGE_FILES.get();
        // 只重置游标。重新启用也要检查停用期间留下的文件。
        if (bytes != limitBytes || age != lifetime) nextScan = 0;
        if (cars != carriageLimit) initialScan = false;
        limitBytes = bytes;
        lifetime = age;
        carriageLimit = cars;
        scheduler.beginTick();
        carriageScheduler.beginTick();
    }

    synchronized void observe(Path directory) {
        if (directories.add(directory)) observed.add(directory);
    }

    public synchronized void allowBackground(boolean maintenanceOnly) {
        if (limitBytes > 0 && nextScan < observed.size()) {
            var path = observed.get(nextScan);
            if (scheduler.submit(Priority.MAINTENANCE, new DirectoryJob<>(path, null))) nextScan++;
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

    synchronized <T> CompletableFuture<Map<String, T>> recent(Path directory, BiConsumer<Path, Map<String, T>> loader) {
        observe(directory);
        var job = new DirectoryJob<>(directory, loader);
        if (!scheduler.submit(Priority.GEOMETRY, job)) job.abort();
        return job.result;
    }

    private record Stored(Path path, long time, long bytes) {}

    /** 目录游标只在工作线程推进。预读每批解码一个文件，清理前重新确认文件未被替换。 */
    private final class DirectoryJob<T> implements CacheIoScheduler.Job {
        final Path directory;
        final BiConsumer<Path, Map<String, T>> loader;
        final CompletableFuture<Map<String, T>> result = new CompletableFuture<>();
        final Map<String, T> loaded = new HashMap<>();
        final List<Stored> files = new ArrayList<>();
        DirectoryStream<Path> stream;
        Iterator<Path> cursor;
        int index;
        long bytes;
        boolean carriages;

        DirectoryJob(Path directory, BiConsumer<Path, Map<String, T>> loader) {
            this.directory = directory;
            this.loader = loader;
        }

        private void publishSize() {
            synchronized (DiskMaintenance.this) {
                long previous = routeSizes.getOrDefault(directory, 0L);
                routeSizes.put(directory, bytes);
                routeBytes = Math.max(0, routeBytes) + bytes - previous;
            }
        }

        @Override
        public boolean runBatch() throws IOException {
            if (session.active() && cursor == null && loader == null && Files.notExists(directory)) {
                if (carriages) {
                    carriageBytes = 0;
                    trimmingCarriages = false;
                } else publishSize();
                result.complete(Map.of());
                return true;
            }
            if (!session.active() || result.isCancelled() || (carriages ? carriageLimit == 0 : limitBytes == 0) || !Files.isDirectory(directory)) {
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
            if (loader != null) {
                if (index < Math.min(16, files.size())) {
                    loader.accept(files.get(index++).path, loaded);
                    return false;
                }
            } else {
                for (int i = 0; i < 64 && index < files.size(); i++) {
                    if ((carriages ? carriageScheduler : scheduler).yieldBackground()) return false;
                    var file = files.get(index++);
                    bytes += file.bytes;
                    boolean excess = carriages ? index > carriageLimit
                        : index > 2048 || bytes > limitBytes || expired(file.time);
                    if (excess && session.delete(file.path, file.time, file.bytes)) {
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
            result.complete(session.active() ? loaded : Map.of());
            return true;
        }

        @Override
        public void abort() {
            result.complete(Map.of());
        }

        @Override
        public void cancel() {
            if (carriages) trimmingCarriages = false;
            if (!session.active() || (carriages ? carriageScheduler : scheduler).closing()) {
                abortQueued();
                return;
            }
            abort();
            if (stream != null) closeStream(stream);
            stream = null;
        }

        @Override
        public void abortQueued() {
            abort();
            // 调度器已独占摘出该任务。后台只捕获目录流，避免挂住整个旧队列。
            var abandoned = stream;
            stream = null;
            if (abandoned != null) {
                Thread.ofPlatform().daemon().name("Skyrail directory cleanup").start(() -> closeStream(abandoned));
            }
        }

        private static void closeStream(DirectoryStream<Path> stream) {
            try {
                stream.close();
            } catch (IOException failure) {
                LogUtils.getLogger().debug("Cannot close cache directory", failure);
            }
        }
    }
}
