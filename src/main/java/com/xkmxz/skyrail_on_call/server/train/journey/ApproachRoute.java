package com.xkmxz.skyrail_on_call.server.train.journey;

import com.simibubi.create.content.trains.entity.Train;
import com.simibubi.create.content.trains.entity.TravellingPoint;
import com.simibubi.create.content.trains.graph.TrackEdge;
import com.simibubi.create.content.trains.graph.TrackNode;
import com.simibubi.create.content.trains.graph.TrackNodeLocation;
import com.xkmxz.skyrail_on_call.train.state.JourneyState;
import com.xkmxz.skyrail_on_call.train.state.TemporaryTrain;
import java.util.List;
import java.util.Map;
import javax.annotation.Nullable;

/** 仅对叫车进站的前导轮选路，后续轮对继续使用 Create 的跟随逻辑。 */
public record ApproachRoute(Map<TrackNodeLocation, TrackNodeLocation> exits) {
    public static final ApproachRoute EMPTY = new ApproachRoute(Map.of());

    public static ApproachRoute of(@Nullable Train train) {
        if (train == null) return EMPTY;
        var journey = ((TemporaryTrain) train).skyrail$journey();
        if (journey == null || journey.phase() != JourneyState.Phase.APPROACH || journey.exits().isEmpty()) return EMPTY;
        return new ApproachRoute(journey.exits());
    }

    public boolean matches(TrackNode junction, TrackNode exit) {
        var target = exits.get(junction.getLocation());
        return target == null || target.equals(exit.getLocation());
    }

    @Nullable
    public Map.Entry<TrackNode, TrackEdge> select(TrackNode junction, List<Map.Entry<TrackNode, TrackEdge>> options) {
        var target = exits.get(junction.getLocation());
        if (target == null) return null;
        for (var option : options) {
            if (target.equals(option.getKey().getLocation())) return option;
        }
        return null;
    }

    public static TravellingPoint.ITrackSelector control(Train train, TravellingPoint point,
                                                         TravellingPoint.ITrackSelector fallback) {
        var route = of(train);
        if (route.exits.isEmpty()) return fallback;
        return (graph, options) -> {
            var selected = route.select(point.node2, options.getSecond());
            return selected == null ? fallback.apply(graph, options) : selected;
        };
    }
}
