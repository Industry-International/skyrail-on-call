package com.xkmxz.skyrail_on_call.server.train.navigation;

import com.xkmxz.skyrail_on_call.config.Config;
import com.xkmxz.skyrail_on_call.server.menu.NavigationMenu;
import com.xkmxz.skyrail_on_call.server.train.runtime.ComponentLifecycle;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.UUID;
import net.minecraft.server.level.ServerPlayer;

/** 主线程按玩家轮转。更新已有请求保留排队位置，处理过的玩家回到队尾。 */
public final class PreviewScheduler {
    private static final class Pending {
        final ServerPlayer player;
        final NavigationMenu menu;
        Runnable selection;
        Runnable check;

        Pending(ServerPlayer player, NavigationMenu menu) {
            this.player = player;
            this.menu = menu;
        }
    }

    private final LinkedHashMap<UUID, Pending> queue = new LinkedHashMap<>();

    public PreviewScheduler(ComponentLifecycle events) {
        events.onLogout(player -> queue.remove(player.getUUID()));
        events.onShutdown(queue::clear);
    }

    public void submit(ServerPlayer player, NavigationMenu menu, boolean check, Runnable calculation) {
        UUID id = player.getUUID();
        var pending = queue.get(id);
        if (pending == null || pending.menu != menu) {
            pending = new Pending(player, menu);
            queue.put(id, pending);
        }
        if (check) {
            pending.check = calculation;
        } else {
            pending.selection = calculation;
            pending.check = null;
        }
    }

    public void cancel(ServerPlayer player, NavigationMenu menu) {
        var pending = queue.get(player.getUUID());
        if (pending != null && pending.menu == menu) queue.remove(player.getUUID());
    }

    public void tick() {
        if (queue.isEmpty()) return;
        long start = System.nanoTime();
        long budget = Config.runtime(Config.PREVIEW_BUDGET) * 1_000_000L;
        int limit = Config.runtime(Config.PREVIEW_REQUESTS);
        var served = new HashSet<UUID>();
        while (!queue.isEmpty() && served.size() < limit) {
            if (!served.isEmpty() && System.nanoTime() - start >= budget) break;
            // 回调可以取消其他玩家的任务。再次遇到已处理的玩家时，本轮已结束。
            if (served.contains(queue.firstEntry().getKey())) break;
            var entry = queue.pollFirstEntry();
            var pending = entry.getValue();
            var player = pending.player;
            if (player.isRemoved() || player.containerMenu != pending.menu || !pending.menu.stillValid(player)) continue;
            Runnable work = pending.selection;
            if (work == null) {
                work = pending.check;
            } else if (pending.check != null) {
                pending.selection = null;
                queue.put(entry.getKey(), pending);
            }
            served.add(entry.getKey());
            work.run();
        }
    }
}
