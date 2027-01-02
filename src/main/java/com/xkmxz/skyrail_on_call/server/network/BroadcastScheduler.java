package com.xkmxz.skyrail_on_call.server.network;

import com.simibubi.create.Create;
import com.simibubi.create.content.trains.entity.AddTrainPacket;
import com.simibubi.create.content.trains.entity.RemoveTrainPacket;
import com.simibubi.create.content.trains.entity.Train;
import com.xkmxz.skyrail_on_call.config.Config;
import com.xkmxz.skyrail_on_call.server.network.NetworkDiagnostics.Metric;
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
    private final NetworkBudget recipients = new NetworkBudget();
    private final NetworkBudget payload = new NetworkBudget();
    private final Map<UUID, Integer> preparing = new LinkedHashMap<>();
    private int limitedAt = Integer.MIN_VALUE;
    private int budgetTick;
    private long deliveries, estimatedBytes, peakDeliveries, peakBytes, limitedTicks, forced;

    public Budget budget() {
        int oldest = pending.isEmpty() ? 0 : server.getTickCount() - pending.values().iterator().next().queuedAt;
        for (int since : preparing.values()) oldest = Math.max(oldest, server.getTickCount() - since);
        return new Budget(pending.size() + preparing.size(), oldest, limitedTicks, forced, peakDeliveries, peakBytes,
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
            int since = preparing.getOrDefault(train.id, server.getTickCount());
            send(train, change, server.getTickCount() - since);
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
        broadcast(train, "remove", 0, 0, true);
        removals++;
    }

    // 在注册前等待，避免车厢追踪包先于 Create 的列车注册包到达。
    public boolean deferSpawn(Train train) {
        refresh();
        int since = preparing.computeIfAbsent(train.id, id -> budgetTick);
        return blocked(train.carriages.size(), budgetTick - since, priorityDelay());
    }

    private static int priorityDelay() {
        return Math.min(Config.runtime(Config.BROADCAST_PRIORITY), Config.runtime(Config.BROADCAST_DELAY));
    }

    public void finishPreparation(Train train) {
        preparing.remove(train.id);
    }

    private void send(Train train, TrainChange change, int wait) {
        String event = switch (change) {
            case SPAWN -> "spawn";
            case FORMATION -> "edit";
            case OWNER -> "owner";
            default -> throw new IllegalArgumentException("Unexpected broadcast " + change);
        };
        broadcast(train, event, train.carriages.size(), wait, change == TrainChange.FORMATION && !pending.containsKey(train.id));
        if (change == TrainChange.SPAWN) spawns++;
        else if (change == TrainChange.FORMATION) edits++;
        else owners++;
    }

    private void refresh() {
        int tick = server.getTickCount();
        if (budgetTick != tick) {
            budgetTick = tick;
            deliveries = estimatedBytes = 0;
        }
        long people = Config.runtime(Config.BROADCAST_DELIVERIES);
        long bytes = Config.runtime(Config.BROADCAST_KIB) * 1024L;
        int burst = Config.runtime(Config.BROADCAST_BURST);
        recipients.refresh(tick, people, people * burst);
        payload.refresh(tick, bytes, bytes * burst);
    }

    private boolean limited(int players, long bytes) {
        boolean people = recipients.blocked(players);
        boolean size = payload.blocked(bytes);
        if (!people && !size) return false;
        if (limitedAt != budgetTick) {
            limitedAt = budgetTick;
            limitedTicks++;
        }
        traffic.diagnostics.count(people && size ? Metric.BOTH : people ? Metric.DELIVERIES : Metric.BYTES);
        return true;
    }

    private boolean blocked(int cars, int wait, int delay) {
        int players = server.getPlayerList().getPlayerCount();
        if (!limited(players, (long) players * traffic.estimator.estimate(cars))) return false;
        if (wait < delay) return true;
        forced++;
        traffic.diagnostics.count(Metric.DEADLINE);
        return false;
    }

    private void broadcast(Train train, String event, int cars, int wait, boolean immediate) {
        refresh();
        int players = server.getPlayerList().getPlayerCount();
        int estimate = traffic.estimator.estimate(cars);
        long bytes = (long) players * estimate;
        if (immediate && limited(players, bytes))
            traffic.diagnostics.count(Metric.PRIORITY);
        if (recipients.oversized(players) || payload.oversized(bytes)) traffic.diagnostics.count(Metric.OVERSIZE);
        NetworkGateway.broadcast(server, traffic, train.id, event, cars, estimate,
            cars == 0 ? new RemoveTrainPacket(train) : new AddTrainPacket(train));
        recipients.charge(players);
        payload.charge(bytes);
        traffic.diagnostics.sent(wait);
        broadcasts++;
        deliveries += players;
        estimatedBytes += bytes;
        peakDeliveries = Math.max(peakDeliveries, deliveries);
        peakBytes = Math.max(peakBytes, estimatedBytes);
    }

    private void flush() {
        published.clear();
        removed.clear();
        if (pending.isEmpty()) return;
        refresh();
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
            int wait = budgetTick - update.queuedAt;
            int delay = update.change == TrainChange.OWNER ? Config.runtime(Config.BROADCAST_DELAY) : priorityDelay();
            if (blocked(train.carriages.size(), wait, delay)) continue;
            send(train, update.change, wait);
            iterator.remove();
        }
    }

    private void clear() {
        preparing.clear();
        pending.clear();
        published.clear();
        removed.clear();
    }
}
