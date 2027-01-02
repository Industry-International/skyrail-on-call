package com.xkmxz.skyrail_on_call.server.train.journey;

import com.simibubi.create.content.trains.entity.TravellingPoint;
import com.simibubi.create.content.trains.graph.TrackGraph;

/** 只在模组的临时探测调用期间启用跨边保护。异常中断后的轮点必须丢弃。 */
public final class ProbeTravel {
    public interface Guard {
        void skyrail$probeBudget(int remaining);
    }

    public static double move(TravellingPoint point, TrackGraph graph, double distance,
                              TravellingPoint.ITrackSelector selector, TravellingPoint.IEdgePointListener listener,
                              TravellingPoint.ITurnListener turns, TravellingPoint.IPortalListener portals) {
        var guard = (Guard) point;
        guard.skyrail$probeBudget(4096);
        try {
            return point.travel(graph, distance, selector, listener, turns, portals);
        } finally {
            guard.skyrail$probeBudget(0);
        }
    }

    private ProbeTravel() {}
}
