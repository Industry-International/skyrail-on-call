package com.xkmxz.skyrail_on_call.client.screen;

import com.xkmxz.skyrail_on_call.server.train.cache.MemoryCache.Stats;
import java.util.Map;
import net.minecraft.client.Minecraft;

/** 连接级统计。异步监测文件任务只更新提交时的实例。 */
public final class ClientCaches {
    private static ClientCaches current = new ClientCaches();
    final NavigationMapCache map = new NavigationMapCache();
    private MonitorCache monitor;

    public static ClientCaches current() {
        return current;
    }

    public void unload(net.minecraft.client.multiplayer.ClientLevel level) {
        map.unload(level);
    }

    public static void disconnect() {
        if (current.monitor != null) current.monitor.close();
        current.map.clear();
        current = new ClientCaches();
    }

    MonitorCache monitor() {
        if (monitor == null) monitor = new MonitorCache(Minecraft.getInstance());
        return monitor;
    }

    void clear(String module) {
        switch (module) {
            case "map" -> map.clear();
            case "monitor" -> monitor().discard();
            default -> throw new IllegalArgumentException(module);
        }
    }

    public Map<String, Stats> snapshot() {
        return Map.of("map", map.stats(), "monitor", monitor().stats());
    }

    public int queued() {
        return map.queued() + monitor().queued();
    }
}
