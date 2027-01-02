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

    private final Map<Train, S> scans = new HashMap<>();

    // 上一刻申请过信号搜索的列车轮流获得配额，避免固定遍历顺序饿死后面的车。
    private final java.util.LinkedHashSet<Train> requested = new java.util.LinkedHashSet<>();
    private final Map<Train, Integer> quotas = new HashMap<>();
    private int spare;
    private int rotation;

    public void beginSearchTick(int budget) {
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
        requested.clear();
        quotas.clear();
    }
}
