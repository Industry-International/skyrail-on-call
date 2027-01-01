package com.xkmxz.skyrail_on_call.server.train.component;

import com.simibubi.create.content.trains.entity.Train;
import com.xkmxz.skyrail_on_call.server.train.motion.MotionConstraints;
import java.util.HashMap;
import java.util.Map;

public final class MotionComponents {
    private final Map<Train, MotionConstraints> limits = new HashMap<>();

    public MotionConstraints get(Train train) {
        return limits.get(train);
    }

    public MotionConstraints require(Train train) {
        return limits.computeIfAbsent(train, ignored -> new MotionConstraints());
    }

    void detach(Train train) {
        limits.remove(train);
    }

    void finishTick() {
        limits.clear();
    }
}
