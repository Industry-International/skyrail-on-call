package com.xkmxz.skyrail_on_call.server.train.network;

import com.simibubi.create.content.trains.entity.Train;
import com.xkmxz.skyrail_on_call.server.menu.ClaimMenu;
import com.xkmxz.skyrail_on_call.server.network.BroadcastScheduler;
import com.xkmxz.skyrail_on_call.server.menu.NavigationMenu;
import com.xkmxz.skyrail_on_call.server.train.runtime.ComponentLifecycle;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainChange;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import net.minecraft.server.MinecraftServer;

public final class TrainSyncQueue {
    private final MinecraftServer server;
    private final BroadcastScheduler scheduler;
    private final Set<UUID> selected = new HashSet<>();
    private final Map<List<Train>, List<Train>> sorted = new IdentityHashMap<>();
    private boolean listChanged;
    private long builds, unchanged, stationHits, sortHits, buildNanos, fallbacks;

    public record Statistics(long builds, long unchanged, long stationHits, long sortHits, long buildNanos,
                             long fallbacks, long requests, long broadcasts, long merged) {}

    public BroadcastScheduler broadcasts() {
        return scheduler;
    }

    public BroadcastScheduler.Budget budget() {
        return scheduler.budget();
    }

    public Statistics statistics() {
        return new Statistics(builds, unchanged, stationHits, sortHits, buildNanos, fallbacks,
            scheduler.requests(), scheduler.broadcasts(), scheduler.merged());
    }

    public void snapshotBuilt(long nanos, boolean identical) {
        builds++;
        buildNanos += nanos;
        if (identical) unchanged++;
    }

    public void stationReuse() {
        stationHits++;
    }

    public void fullFallback() {
        fallbacks++;
    }

    // 索引快照按实例共享，权限、搜索、选中项和动态状态由各菜单单独计算。
    public List<Train> byName(List<Train> trains) {
        if (trains.size() < 2) return trains;
        var cached = sorted.get(trains);
        if (cached != null) {
            sortHits++;
            return cached;
        }
        var result = trains.stream().sorted(Comparator.comparing((Train train) -> train.name.getString())
            .thenComparing(train -> train.id)).toList();
        sorted.put(trains, result);
        return result;
    }

    public TrainSyncQueue(MinecraftServer server, ComponentLifecycle events, BroadcastScheduler scheduler) {
        this.server = server;
        this.scheduler = scheduler;
        events.onDetach(train -> {
            sorted.clear();
            listChanged = true;
        });
        events.onFinishTick(this::flush);
        events.onShutdown(this::clear);
    }

    public void changed(Train train, TrainChange change, UUID previousOwner) {
        var policy = TrainSyncPolicy.forChange(change);
        switch (policy) {
            case LOCAL -> { return; }
            case SELECTED -> {
                selected.add(train.id);
                return;
            }
            case LIST -> {
                if (change != TrainChange.IDENTITY) scheduler.registryChanged(train);
            }
            case OWNER -> {
                if (Objects.equals(previousOwner, train.owner)) return;
                scheduler.ownerChanged(train, previousOwner);
            }
            case ADD -> scheduler.publish(train, change);
            case REMOVE -> scheduler.remove(train);
        }
        sorted.clear();
        listChanged = true;
    }

    private void flush() {
        sorted.clear();
        if (!listChanged && selected.isEmpty()) return;
        try {
            for (var player : server.getPlayerList().getPlayers()) {
                if (player.containerMenu instanceof NavigationMenu menu)
                    menu.invalidateTrains(listChanged, selected);
                else if (player.containerMenu instanceof ClaimMenu claims)
                    claims.invalidateTrains(listChanged, selected);
            }
        } finally {
            clear();
        }
    }

    private void clear() {
        sorted.clear();
        selected.clear();
        listChanged = false;
    }
}
