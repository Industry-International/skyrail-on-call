package com.xkmxz.skyrail_on_call.server.train.network;

import com.simibubi.create.Create;
import com.simibubi.create.content.trains.entity.AddTrainPacket;
import com.simibubi.create.content.trains.entity.RemoveTrainPacket;
import com.simibubi.create.content.trains.entity.Train;
import com.xkmxz.skyrail_on_call.server.menu.ClaimMenu;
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
import java.util.function.Consumer;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.MinecraftServer;

public final class TrainSyncQueue {
    public record Broadcast(Train train, String event, CustomPacketPayload packet) {}

    private final MinecraftServer server;
    private final Consumer<Broadcast> send;
    private final Map<Train, UUID> owners = new IdentityHashMap<>();
    private final Set<UUID> selected = new HashSet<>();
    private final Map<List<Train>, List<Train>> sorted = new IdentityHashMap<>();
    private final Set<UUID> published = new HashSet<>();
    private final Set<UUID> removed = new HashSet<>();
    private final Map<Train, TrainChange> pending = new IdentityHashMap<>();
    private boolean listChanged;
    private long builds, unchanged, stationHits, sortHits, buildNanos, fallbacks;
    private long requests, broadcasts, merged;

    public record Statistics(long builds, long unchanged, long stationHits, long sortHits, long buildNanos,
                             long fallbacks, long requests, long broadcasts, long merged) {}

    public Statistics statistics() {
        return new Statistics(builds, unchanged, stationHits, sortHits, buildNanos, fallbacks, requests, broadcasts, merged);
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

    public TrainSyncQueue(MinecraftServer server, ComponentLifecycle events, Consumer<Broadcast> send) {
        this.server = server;
        this.send = send;
        events.onDetach(train -> {
            owners.remove(train);
            pending.remove(train);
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
                sorted.clear();
                if (change != TrainChange.IDENTITY) {
                    published.remove(train.id);
                    removed.remove(train.id);
                    pending.remove(train);
                }
                // 同一实例可能暂时注销后重新注册，刻末按最终注册实例复核所有者。
                listChanged = true;
                return;
            }
            case OWNER -> {
                if (Objects.equals(previousOwner, train.owner)) return;
                // null 也是有效的原始所有者，不能用 putIfAbsent 覆盖。
                requests++;
                if (pending.containsKey(train) || owners.containsKey(train)) merged++;
                else owners.put(train, previousOwner);
            }
            case ADD -> {
                if (Create.RAILWAYS.trains.get(train.id) != train) return;
                requests++;
                if (owners.containsKey(train)) {
                    owners.remove(train);
                    merged++;
                }
                removed.remove(train.id);
                // 首次注册立即发布，后续编组变更仅在刻末发送最终状态。
                if (published.add(train.id)) publish(train, change);
                else if (pending.put(train, change) != null) merged++;
            }
            case REMOVE -> {
                owners.remove(train);
                pending.remove(train);
                published.remove(train.id);
                if (Create.RAILWAYS.trains.containsKey(train.id)) return;
                requests++;
                if (removed.add(train.id)) broadcast(new Broadcast(train, "remove", new RemoveTrainPacket(train)));
                else merged++;
            }
        }
        sorted.clear();
        listChanged = true;
    }

    private void publish(Train train, TrainChange change) {
        broadcast(new Broadcast(train, change == TrainChange.SPAWN ? "spawn" : "edit", new AddTrainPacket(train)));
    }

    private void broadcast(Broadcast update) {
        send.accept(update);
        broadcasts++;
    }

    private void flush() {
        sorted.clear();
        if (!listChanged && selected.isEmpty()) return;
        try {
            pending.forEach((train, change) -> {
                if (Create.RAILWAYS.trains.get(train.id) == train) publish(train, change);
            });
            owners.forEach((train, previous) -> {
                if (Create.RAILWAYS.trains.get(train.id) == train && !Objects.equals(previous, train.owner))
                    broadcast(new Broadcast(train, "owner", new AddTrainPacket(train)));
            });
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
        published.clear();
        removed.clear();
        pending.clear();
        owners.clear();
        selected.clear();
        listChanged = false;
    }
}
