package com.xkmxz.skyrail_on_call.server.network;

import com.simibubi.create.Create;
import com.simibubi.create.content.trains.entity.AddTrainPacket;
import com.simibubi.create.content.trains.entity.RemoveTrainPacket;
import com.simibubi.create.content.trains.entity.Train;
import com.xkmxz.skyrail_on_call.config.Config;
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

/** 首次发布和移除立即发送。合并更新按首次入队顺序跨刻调度。 */
public final class BroadcastScheduler {
    private record Pending(Train train, TrainChange change, UUID originalOwner, int queuedAt) {}

    public record Budget(int queued, int oldest, long limitedTicks, long forced, long peakDeliveries,
                         long peakBytes, long spawns, long edits, long owners, long removals) {}

    private long spawns, edits, owners, removals;
    private int budgetTick;
    private long deliveries, estimatedBytes, peakDeliveries, peakBytes, limitedTicks, forced;

    public Budget budget() {
        int oldest = pending.isEmpty() ? 0 : server.getTickCount() - pending.values().iterator().next().queuedAt;
        return new Budget(pending.size(), oldest, limitedTicks, forced, peakDeliveries, peakBytes,
            spawns, edits, owners, removals);
    }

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
        if (queued != null) pending.remove(train.id);
        pending.put(train.id, new Pending(train, TrainChange.OWNER, previous, server.getTickCount()));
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
        var queued = pending.get(train.id);
        int queuedAt = queued == null ? server.getTickCount() : queued.queuedAt;
        if (queued != null) merged++;
        pending.put(train.id, new Pending(train, change, null, queuedAt));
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
        removals++;
        account(false);
    }

    private void send(Train train, TrainChange change) {
        String event = switch (change) {
            case SPAWN -> "spawn";
            case FORMATION -> "edit";
            case OWNER -> "owner";
            default -> throw new IllegalArgumentException("Unexpected broadcast " + change);
        };
        NetworkGateway.broadcast(server, traffic, train.id, event, new AddTrainPacket(train));
        if (change == TrainChange.SPAWN) spawns++;
        else if (change == TrainChange.FORMATION) edits++;
        else owners++;
        account(true);
    }

    private void resetBudgetIfNeeded() {
        int tick = server.getTickCount();
        if (budgetTick == tick) return;
        budgetTick = tick;
        deliveries = estimatedBytes = 0;
    }

    private void account(boolean add) {
        resetBudgetIfNeeded();
        broadcasts++;
        int players = server.getPlayerList().getPlayerCount();
        deliveries += players;
        estimatedBytes += (long) players * traffic.estimatedSize(add);
        peakDeliveries = Math.max(peakDeliveries, deliveries);
        peakBytes = Math.max(peakBytes, estimatedBytes);
    }

    private boolean overBudget(int players) {
        // 单次广播即超出预算时，仍允许空闲刻发送一辆，避免队首饥饿。
        if (deliveries == 0 || players == 0) return false;
        int limit = Config.BROADCAST_DELIVERIES.get();
        long bytes = Config.BROADCAST_KIB.get() * 1024L;
        return limit > 0 && deliveries + players > limit
            || bytes > 0 && estimatedBytes + (long) players * traffic.estimatedSize(true) > bytes;
    }

    private void flush() {
        published.clear();
        removed.clear();
        if (pending.isEmpty()) return;
        resetBudgetIfNeeded();
        int players = server.getPlayerList().getPlayerCount();
        var iterator = pending.values().iterator();
        while (iterator.hasNext()) {
            var update = iterator.next();
            Train train = update.train;
            // 跨刻期间新登录玩家可能已看到中间所有者，仍需收到最终状态。
            boolean reverted = update.change == TrainChange.OWNER && update.queuedAt == budgetTick
                && Objects.equals(update.originalOwner, train.owner);
            if (Create.RAILWAYS.trains.get(train.id) != train || reverted) {
                iterator.remove();
                continue;
            }
            if (overBudget(players)) {
                if (budgetTick - update.queuedAt < Config.BROADCAST_DELAY.get()) {
                    limitedTicks++;
                    break;
                }
                forced++;
            }
            send(train, update.change);
            iterator.remove();
        }
    }

    private void clear() {
        pending.clear();
        published.clear();
        removed.clear();
    }
}
