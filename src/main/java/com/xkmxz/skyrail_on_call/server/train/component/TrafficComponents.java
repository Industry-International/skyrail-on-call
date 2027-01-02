package com.xkmxz.skyrail_on_call.server.train.component;

import com.simibubi.create.content.trains.entity.Train;
import com.xkmxz.skyrail_on_call.server.train.traffic.Dispatch;
import com.xkmxz.skyrail_on_call.server.train.traffic.RouteIndex;
import com.xkmxz.skyrail_on_call.server.train.runtime.ComponentLifecycle;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainPhase;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainRuntime;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

public final class TrafficComponents {
    public TrafficComponents(ComponentLifecycle events) {
        events.onDetach(this::detach);
    }

    // 会车规划依赖登记顺序。
    public final RouteIndex routes = new RouteIndex();
    private final Set<Train> cruising = new HashSet<>();
    private final Map<Train, Dispatch> dispatches = new LinkedHashMap<>();
    private long trafficTick;
    private long sequence;
    private long cycleCursor;

    public long tick() {
        return trafficTick;
    }

    public void advance() {
        TrainRuntime.expect(TrainPhase.TRAFFIC);
        trafficTick++;
    }

    public Dispatch require(Train train, Consumer<Dispatch> initialize) {
        return dispatches.computeIfAbsent(train, key -> {
            var state = new Dispatch(this::tick, sequence++);
            initialize.accept(state);
            return state;
        });
    }

    public Dispatch dispatch(Train train) {
        return dispatches.get(train);
    }

    public Set<Train> dispatched() {
        return Collections.unmodifiableSet(dispatches.keySet());
    }

    public long cycleCursor() {
        return cycleCursor;
    }

    public void resumeCyclesAfter(long order) {
        cycleCursor = order + 1;
    }

    public void markCruising(Train train) {
        cruising.add(train);
    }

    public boolean isCruising(Train train) {
        return cruising.contains(train);
    }

    public void clearCruising() {
        cruising.clear();
    }

    public void forget(Train train) {
        dispatches.remove(train);
        for (var state : dispatches.values()) {
            state.forget(train);
        }
    }

    private void detach(Train train) {
        cruising.remove(train);
        routes.remove(train);
        if (dispatches.containsKey(train)) forget(train);
    }
}
