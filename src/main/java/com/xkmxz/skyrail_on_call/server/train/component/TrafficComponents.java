package com.xkmxz.skyrail_on_call.server.train.component;

import com.simibubi.create.content.trains.entity.Train;
import com.xkmxz.skyrail_on_call.server.train.traffic.RailTraffic;
import com.xkmxz.skyrail_on_call.server.train.traffic.RouteIndex;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

public final class TrafficComponents {
    // 会车规划依赖登记顺序。
    public final RouteIndex routes = new RouteIndex();
    public final Set<Train> cruising = new HashSet<>();
    public final Map<Train, RailTraffic.Dispatch> dispatches = new HashMap<>();
    public long trafficTick;
    public long sequence;

    public void forget(Train train) {
        dispatches.remove(train);
        for (var state : dispatches.values()) {
            state.forget(train);
        }
    }

    void detach(Train train) {
        cruising.remove(train);
        routes.remove(train);
        if (dispatches.containsKey(train)) forget(train);
    }
}
