package com.xkmxz.skyrail_on_call.server.network;

import com.xkmxz.skyrail_on_call.config.Config;
import com.xkmxz.skyrail_on_call.server.menu.NavigationMenu;
import com.xkmxz.skyrail_on_call.server.network.NetworkDiagnostics.Metric;
import com.xkmxz.skyrail_on_call.server.train.runtime.ComponentLifecycle;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.BooleanSupplier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;

/** 只在服务端主线程使用。菜单关闭丢弃待发内容，重开菜单沿用连接额度。 */
public final class NavigationScheduler {
    private record Pending(ServerPlayer player, NavigationMenu menu, int since, long bytes,
                           boolean recovery, BooleanSupplier send) {}

    private final MinecraftServer server;
    private final NetworkDiagnostics diagnostics;
    private final NetworkBudget global = new NetworkBudget();
    private final Map<ServerGamePacketListenerImpl, NetworkBudget> connections = new IdentityHashMap<>();
    private final Map<ServerGamePacketListenerImpl, Pending> queue = new LinkedHashMap<>();

    public NavigationScheduler(MinecraftServer server, NetworkDiagnostics diagnostics, ComponentLifecycle events) {
        this.server = server;
        this.diagnostics = diagnostics;
        events.onFinishTick(this::flush);
        events.onLogout(player -> {
            connections.remove(player.connection);
            queue.remove(player.connection);
        });
        events.onShutdown(() -> {
            connections.clear();
            queue.clear();
        });
    }

    public void cancel(ServerPlayer player, NavigationMenu menu) {
        var old = queue.get(player.connection);
        if (old != null && old.menu == menu) queue.remove(player.connection);
    }

    public void submit(ServerPlayer player, NavigationMenu menu, long bytes, boolean recovery, BooleanSupplier send) {
        if (player.containerMenu != menu || !menu.stillValid(player)) return;
        if (!Config.runtime(Config.NAV_BUDGET) || bytes < Config.runtime(Config.NAV_THRESHOLD) * 1024L) {
            queue.remove(player.connection);
            send.getAsBoolean();
            return;
        }
        var old = queue.get(player.connection);
        int since = old != null && old.menu == menu ? old.since : server.getTickCount();
        queue.put(player.connection, new Pending(player, menu, since, bytes, recovery, send));
    }

    private void flush() {
        if (queue.isEmpty()) return;
        int tick = server.getTickCount();
        // 以 1/20 字节为单位，保留低速率的补充余数。
        long rate = Config.runtime(Config.NAV_GLOBAL) * 1024L;
        long burst = Config.runtime(Config.NAV_BURST) * 1024L * 20;
        global.refresh(tick, rate, Math.max(rate, burst));
        flush(tick, burst, true);
        flush(tick, burst, false);
    }

    private void flush(int tick, long burst, boolean recovery) {
        var iterator = queue.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            var task = entry.getValue();
            if (task.recovery != recovery) continue;
            var player = task.player;
            if (player.connection != entry.getKey() || player.containerMenu != task.menu
                || player.isRemoved() || !task.menu.stillValid(player)) {
                iterator.remove();
                continue;
            }
            var local = connections.computeIfAbsent(entry.getKey(), key -> new NetworkBudget());
            local.refresh(tick, Config.runtime(Config.NAV_RATE) * 1024L, burst);
            long cost = task.bytes * 20;
            if (Config.runtime(Config.NAV_BUDGET)) {
                boolean limited = local.blocked(cost);
                boolean shared = global.blocked(cost);
                if (limited) diagnostics.count(Metric.CONNECTION);
                if (shared) diagnostics.count(Metric.GLOBAL);
                if ((limited || shared) && tick - task.since < Config.runtime(Config.NAV_DELAY)) continue;
            }
            iterator.remove();
            if (!task.send.getAsBoolean()) continue;
            local.charge(cost);
            global.charge(cost);
        }
    }
}
