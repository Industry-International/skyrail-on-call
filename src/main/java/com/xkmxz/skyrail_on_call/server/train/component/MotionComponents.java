package com.xkmxz.skyrail_on_call.server.train.component;

import com.simibubi.create.content.trains.entity.Train;
import com.xkmxz.skyrail_on_call.server.train.motion.MotionConstraints;
import com.xkmxz.skyrail_on_call.server.train.runtime.ComponentLifecycle;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainRuntime;
import java.util.HashMap;
import java.util.Map;

public final class MotionComponents {
    public MotionComponents(ComponentLifecycle events) {
        events.onDetach(this::detach);
        events.onFinishTick(limits::clear);
        events.onShutdown(limits::clear);
    }

    private final Map<Train, MotionConstraints> limits = new HashMap<>();

    public MotionConstraints get(Train train) {
        TrainRuntime.checkMotion();
        return limits.get(train);
    }

    public MotionConstraints require(Train train) {
        TrainRuntime.checkMotion();
        return limits.computeIfAbsent(train, ignored -> new MotionConstraints());
    }

    private void detach(Train train) {
        limits.remove(train);
    }
}
