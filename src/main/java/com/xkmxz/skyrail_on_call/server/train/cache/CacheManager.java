package com.xkmxz.skyrail_on_call.server.train.cache;

import com.xkmxz.skyrail_on_call.server.train.runtime.ComponentLifecycle;
import com.xkmxz.skyrail_on_call.server.train.runtime.MonitorWorld;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import java.util.function.Predicate;
import java.nio.file.Path;
import com.xkmxz.skyrail_on_call.config.Config.Performance;
import java.util.function.Consumer;
import java.util.function.IntSupplier;
import java.util.function.ToIntFunction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;

/** 每个服务端独占，所有模块只在逻辑服务端线程访问。 */
public final class CacheManager {
    private record World(UUID id, String folder) {}

    private final Map<String, MemoryCache<?, ?>> modules = new LinkedHashMap<>();
    private final java.util.ArrayDeque<MemoryCache<?, ?>> rotation = new java.util.ArrayDeque<>();
    private World world;
    private final CacheIoScheduler scheduler = new CacheIoScheduler(false);
    private final CacheIoScheduler carriages = new CacheIoScheduler(true);
    private final CacheSession session = new CacheSession();
    private final DiskMaintenance maintenance = new DiskMaintenance(scheduler, carriages, session);
    private final RouteStorage storage = new RouteStorage(scheduler, maintenance, session);
    private long carriageHits;
    private long carriageMisses;
    private final java.util.concurrent.atomic.AtomicLong saved = new java.util.concurrent.atomic.AtomicLong();

    public <T> CompletableFuture<T> readCarriage(Function<CacheSession, T> read, T fallback) {
        if (Performance.CARRIAGE_FILES.get() == 0) return CompletableFuture.completedFuture(fallback);
        var result = new CompletableFuture<T>();
        var job = new CacheIoScheduler.Job() {
            public boolean runBatch() {
                if (!result.isCancelled()) {
                    T value = read.apply(session);
                    result.complete(session.active() ? value : fallback);
                }
                return true;
            }

            public void cancel() {
                result.complete(fallback);
            }
        };
        if (!carriages.submit(CacheIoScheduler.Priority.READ, job)) job.cancel();
        return result;
    }

    public void carriageResult(boolean valid) {
        if (valid) carriageHits++;
        else carriageMisses++;
    }

    private final java.util.Set<Path> pending = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private long mergedWrites;

    public void writeCarriage(Predicate<CacheSession> write, Path file) {
        if (Performance.CARRIAGE_FILES.get() == 0) return;
        // 文件名由模板内容及版本决定，相同文件只需提交一次。
        if (!pending.add(file)) {
            mergedWrites++;
            return;
        }
        var job = new CacheIoScheduler.Job() {
            public boolean runBatch() {
                if (write.test(session)) {
                    saved.incrementAndGet();
                    maintenance.trimCarriages(file.getParent());
                }
                pending.remove(file);
                return true;
            }

            public void cancel() {
                pending.remove(file);
            }
        };
        if (!carriages.submit(CacheIoScheduler.Priority.WRITE, job)) job.cancel();
    }

    public Map<String, Long> metrics() {
        var values = new LinkedHashMap<String, Long>();
        scheduler.metrics(values);
        carriages.metrics(values);
        values.put("carMergedWrites", mergedWrites);
        storage.metrics(values);
        maintenance.metrics(values);
        values.put("carHits", carriageHits);
        values.put("carMisses", carriageMisses);
        values.put("carSaved", saved.get());
        return values;
    }
    private long tick;

    public CacheManager(ComponentLifecycle events) {
        events.onBeginTick(() -> {
            tick++;
            maintenance.beginTick();
        });
        events.onFinishTick(this::maintain);
        events.onShutdown(this::clear);
    }

    // ServerAboutToStart 时主世界尚未就绪，首次使用时再取得持久身份。
    public void bind(MinecraftServer server) {
        if (world == null) {
            var root = server.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize();
            world = new World(MonitorWorld.id(server), root.getFileName().toString());
            storage.bind(world.id, world.folder);
        }
    }

    public RouteStorage storage() {
        return storage;
    }

    public <K, V> MemoryCache<K, V> register(String name, IntSupplier capacity, long idleTicks,
                                             ToIntFunction<V> weight) {
        var module = new MemoryCache<K, V>(name, () -> tick, capacity, idleTicks, weight);
        if (modules.putIfAbsent(name, module) != null) throw new IllegalArgumentException(name);
        rotation.addLast(module);
        return module;
    }

    private void maintain() {
        int remaining = 16;
        for (int i = 0; i < rotation.size() && remaining > 0; i++) {
            var module = rotation.removeFirst();
            rotation.addLast(module);
            remaining -= module.trim(remaining);
        }
    }

    public void describe(Consumer<String> output) {
        output.accept("缓存会话 generation=" + session.generation() + " active=" + session.active());
        if (world != null) output.accept("缓存世界=" + world.folder + " uuid=" + world.id);
        output.accept(storage.describe());
        output.accept("车厢磁盘 " + carriages.describe());
        modules.forEach((name, module) -> output.accept("缓存 " + name + " " + module.stats()));
    }

    public Map<String, MemoryCache.Stats> snapshot() {
        var result = new LinkedHashMap<String, MemoryCache.Stats>();
        modules.forEach((name, module) -> result.put(name, module.stats()));
        return java.util.Collections.unmodifiableMap(result);
    }

    public void close() {
        long deadline = System.nanoTime() + 2_000_000_000L;
        // 两条队列同时排空已接受的写入，共用停服期限。
        try {
            scheduler.beginClose();
            carriages.beginClose();
            scheduler.await(deadline);
            carriages.await(deadline);
        } finally {
            session.expire();
            scheduler.abortRemaining();
            carriages.abortRemaining();
            pending.clear();
        }
    }

    public void clear(String name) {
        var module = modules.get(name);
        if (module != null) module.clear();
    }

    public void clear() {
        modules.values().forEach(MemoryCache::clear);
    }
}
