package com.xkmxz.skyrail_on_call.server.train.component;

import com.simibubi.create.content.trains.entity.Train;
import com.xkmxz.skyrail_on_call.server.train.motion.MotionConstraints;
import com.xkmxz.skyrail_on_call.server.train.runtime.ComponentLifecycle;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainRuntime;
import java.util.IdentityHashMap;
import java.util.Map;

public final class MotionComponents {
    public MotionComponents(ComponentLifecycle events) {
        events.onDetach(this::detach);
        events.onFinishTick(this::finishTick);
        events.onShutdown(() -> {
            limits.clear();
            previous.clear();
        });
    }

    private Map<Train, MotionConstraints> limits = new IdentityHashMap<>();
    private Map<Train, MotionConstraints> previous = new IdentityHashMap<>();

    private void finishTick() {
        limits.forEach((train, state) -> state.finish(train.speed, train.targetSpeed));
        previous.clear();
        var empty = previous;
        previous = limits;
        limits = empty;
    }

    public MotionConstraints.Report report(Train train) {
        var state = previous.get(train);
        return state == null ? null : state.report();
    }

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
        previous.remove(train);
    }
}
