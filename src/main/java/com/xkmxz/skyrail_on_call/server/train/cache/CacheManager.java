package com.xkmxz.skyrail_on_call.server.train.cache;

import com.xkmxz.skyrail_on_call.server.train.runtime.ComponentLifecycle;
import com.xkmxz.skyrail_on_call.server.train.runtime.MonitorWorld;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.IntSupplier;
import java.util.function.ToIntFunction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;

/** 每个服务端独占，所有模块只在逻辑服务端线程访问。 */
public final class CacheManager {
    private record World(UUID id, String folder) {}

    private final Map<String, MemoryCache<?, ?>> modules = new LinkedHashMap<>();
    private World world;
    private final RouteStorage storage = new RouteStorage();
    private long tick;

    public CacheManager(ComponentLifecycle events) {
        events.onBeginTick(() -> {
            tick++;
            storage.beginTick();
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
        var module = new MemoryCache<K, V>(() -> tick, capacity, idleTicks, weight);
        if (modules.putIfAbsent(name, module) != null) throw new IllegalArgumentException(name);
        return module;
    }

    private void maintain() {
        int remaining = 16;
        for (var module : modules.values()) {
            remaining -= module.trim(remaining);
            if (remaining == 0) break;
        }
    }

    public void describe(Consumer<String> output) {
        if (world != null) output.accept("缓存世界=" + world.folder + " uuid=" + world.id);
        output.accept(storage.describe());
        modules.forEach((name, module) -> output.accept("缓存 " + name + " " + module.stats()));
    }

    public void clear() {
        modules.values().forEach(MemoryCache::clear);
    }
}
