package com.xkmxz.skyrail_on_call.server.train.component;

import com.simibubi.create.content.trains.entity.Train;
import com.xkmxz.skyrail_on_call.server.train.driving.DriverCruise;
import com.xkmxz.skyrail_on_call.server.train.journey.StationStops;
import com.xkmxz.skyrail_on_call.server.train.motion.MotionResolver;
import java.util.HashMap;
import java.util.Map;

public final class DrivingComponents {
    public final Map<Train, StationStops> stops = new HashMap<>();
    public final Map<Train, DriverCruise.Session> sessions = new HashMap<>();
    public final Map<Train, DriverCruise.Cruise> cruises = new HashMap<>();

    void detach(Train train) {
        sessions.remove(train);
        stops.remove(train);
        if (cruises.remove(train) != null) MotionResolver.release(train);
    }
}
