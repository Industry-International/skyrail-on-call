package com.xkmxz.skyrail_on_call.server.train.component;

import com.simibubi.create.content.trains.entity.Train;
import com.xkmxz.skyrail_on_call.server.train.runtime.ComponentLifecycle;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainPhase;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainRuntime;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;

public final class SignalComponents<S extends SignalComponents.Reservation> {
    public SignalComponents(ComponentLifecycle events) {
        events.onDetach(train -> {
            requested.remove(train);
            reviews.remove(train);
            grants.remove(train);
            quotas.remove(train);
            detach(train);
        });
        events.onShutdown(this::close);
    }

    public interface Reservation {
        void withdraw();
        boolean expired();
        boolean stopped();
    }

    public int size() {
        return scans.size();
    }

    private final Map<Train, S> scans = new HashMap<>();

    // 上一刻申请过信号搜索的列车轮流获得配额，避免固定遍历顺序饿死后面的车。
    private final java.util.LinkedHashSet<Train> requested = new java.util.LinkedHashSet<>();
    private final Map<Train, Integer> quotas = new HashMap<>();
    private int spare;
    private int rotation;

    // 同一条进路的历史点必须在同一刻复核。按申请顺序为整批预留额度。
    private final Map<Train, Integer> reviews = new java.util.LinkedHashMap<>();
    private final Map<Train, Integer> grants = new HashMap<>();
    private int reviewLeft;
    private int reviewLimit;

    public boolean review(Train train, int cost) {
        var grant = grants.remove(train);
        if (grant != null) reviewLeft += grant;
        if (cost <= reviewLeft) {
            reviews.remove(train);
            reviewLeft -= cost;
            return true;
        }
        if (cost <= reviewLimit) reviews.put(train, cost);
        return false;
    }

    public void beginSearchTick(int budget, int reviewBudget) {
        reviewLimit = reviewBudget;
        reviewLeft = reviewBudget;
        grants.clear();
        var pending = reviews.entrySet().iterator();
        while (pending.hasNext()) {
            var request = pending.next();
            int cost = request.getValue();
            if (cost > reviewLimit || !scans.containsKey(request.getKey())) {
                pending.remove();
                continue;
            }
            if (cost > reviewLeft) break;
            grants.put(request.getKey(), cost);
            reviewLeft -= cost;
            pending.remove();
        }
        quotas.clear();
        spare = budget;
        if (requested.isEmpty()) return;
        var order = new java.util.ArrayList<>(requested);
        requested.clear();
        java.util.Collections.rotate(order, -(rotation++ % order.size()));
        int share = budget / order.size();
        int extra = budget % order.size();
        for (var train : order) {
            int count = share + (extra-- > 0 ? 1 : 0);
            quotas.put(train, count);
            spare -= count;
        }
    }

    private int grant(Train train) {
        requested.add(train);
        var quota = quotas.remove(train);
        if (quota != null) return quota;
        int grant = Math.min(spare, 64);
        spare -= grant;
        return grant;
    }

    public boolean takeEdge(Train train) {
        int count = grant(train);
        if (count <= 0) return false;
        quotas.put(train, count - 1);
        return true;
    }

    public S get(Train train) {
        return scans.get(train);
    }

    public void register(Train train, S scan) {
        if (scans.putIfAbsent(train, scan) != null) throw new IllegalStateException("Duplicate signal reservation");
    }

    public void finishTick(Consumer<Train> changed) {
        TrainRuntime.expect(TrainPhase.DRIVING);
        var iterator = scans.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            var scan = entry.getValue();
            if (!scan.expired()) continue;
            var train = entry.getKey();
            scan.withdraw();
            iterator.remove();
            if (scan.stopped()) changed.accept(train);
        }
    }

    public S detach(Train train) {
        var scan = scans.remove(train);
        if (scan != null) scan.withdraw();
        return scan;
    }

    private void close() {
        scans.values().forEach(Reservation::withdraw);
        scans.clear();
        reviews.clear();
        grants.clear();
        requested.clear();
        quotas.clear();
    }
}
