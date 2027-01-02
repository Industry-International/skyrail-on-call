package com.xkmxz.skyrail_on_call.server.network;

import com.simibubi.create.Create;
import com.simibubi.create.content.trains.entity.AddTrainPacket;
import com.simibubi.create.content.trains.entity.RemoveTrainPacket;
import com.simibubi.create.content.trains.entity.Train;
import com.xkmxz.skyrail_on_call.server.train.runtime.ComponentLifecycle;
import com.xkmxz.skyrail_on_call.server.train.runtime.NetworkTraffic;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainChange;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import net.minecraft.server.MinecraftServer;

/** 首次发布和移除立即发送。刻末按首次排队顺序发布每辆车的最终状态。 */
public final class BroadcastScheduler {
    private record Pending(Train train, TrainChange change, UUID originalOwner) {}

    private final MinecraftServer server;
    private final NetworkTraffic traffic;
    private final Map<UUID, Pending> pending = new LinkedHashMap<>();
    private final Map<UUID, Train> published = new LinkedHashMap<>();
    private final Set<UUID> removed = new HashSet<>();
    private long requests, broadcasts, merged;

    public BroadcastScheduler(MinecraftServer server, NetworkTraffic traffic, ComponentLifecycle events) {
        this.server = server;
        this.traffic = traffic;
        events.onDetach(this::discard);
        events.onFinishTick(this::flush);
        events.onShutdown(this::clear);
    }

    public long requests() { return requests; }
    public long broadcasts() { return broadcasts; }
    public long merged() { return merged; }

    private void discard(Train train) {
        var queued = pending.get(train.id);
        if (queued != null && queued.train == train) pending.remove(train.id);
        if (published.get(train.id) == train) published.remove(train.id);
    }

    public void registryChanged(Train train) {
        var queued = pending.get(train.id);
        // 暂时注销又重新注册时，原所有者仍是刻末比较基准。
        if (queued != null && queued.train == train && queued.change != TrainChange.OWNER)
            pending.remove(train.id);
        if (published.get(train.id) == train) published.remove(train.id);
        if (Create.RAILWAYS.trains.get(train.id) == train) removed.remove(train.id);
    }

    public void ownerChanged(Train train, UUID previous) {
        requests++;
        var queued = pending.get(train.id);
        if (queued != null && queued.train == train) {
            merged++;
            return;
        }
        pending.put(train.id, new Pending(train, TrainChange.OWNER, previous));
    }

    public void publish(Train train, TrainChange change) {
        if (Create.RAILWAYS.trains.get(train.id) != train) return;
        requests++;
        removed.remove(train.id);
        if (published.put(train.id, train) != train) {
            var queued = pending.remove(train.id);
            if (queued != null && queued.train == train) merged++;
            send(train, change);
            return;
        }
        if (pending.put(train.id, new Pending(train, change, null)) != null) merged++;
    }

    public void remove(Train train) {
        discard(train);
        if (Create.RAILWAYS.trains.containsKey(train.id)) return;
        requests++;
        if (!removed.add(train.id)) {
            merged++;
            return;
        }
        NetworkGateway.broadcast(server, traffic, train.id, "remove", new RemoveTrainPacket(train));
        broadcasts++;
    }

    private void send(Train train, TrainChange change) {
        String event = switch (change) {
            case SPAWN -> "spawn";
            case FORMATION -> "edit";
            case OWNER -> "owner";
            default -> throw new IllegalArgumentException("Unexpected broadcast " + change);
        };
        NetworkGateway.broadcast(server, traffic, train.id, event, new AddTrainPacket(train));
        broadcasts++;
    }

    private void flush() {
        try {
            for (var update : pending.values()) {
                Train train = update.train;
                if (Create.RAILWAYS.trains.get(train.id) != train) continue;
                if (update.change == TrainChange.OWNER && Objects.equals(update.originalOwner, train.owner)) continue;
                send(train, update.change);
            }
        } finally {
            clear();
        }
    }

    private void clear() {
        pending.clear();
        published.clear();
        removed.clear();
    }
}
