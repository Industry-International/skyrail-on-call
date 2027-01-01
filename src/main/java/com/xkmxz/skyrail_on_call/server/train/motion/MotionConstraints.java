package com.xkmxz.skyrail_on_call.server.train.motion;

import com.xkmxz.skyrail_on_call.server.train.journey.CallJourney.StopReason;

public final class MotionConstraints {
    public final MotionAuthority authority = new MotionAuthority();
    private double forward = Double.POSITIVE_INFINITY;
    private double reverse = Double.POSITIVE_INFINITY;
    double forwardTravel = Double.POSITIVE_INFINITY;
    double reverseTravel = Double.POSITIVE_INFINITY;
    StopReason forwardStop = StopReason.NONE;
    StopReason reverseStop = StopReason.NONE;
    boolean contact;

    void limit(int direction, double maximum, StopReason reason) {
        if (direction > 0) {
            forward = Math.min(forward, maximum);
            if (maximum == 0) forwardStop = priority(forwardStop, reason);
        } else {
            reverse = Math.min(reverse, maximum);
            if (maximum == 0) reverseStop = priority(reverseStop, reason);
        }
    }

    private static StopReason priority(StopReason current, StopReason next) {
        if (current == StopReason.TRAIN || next == StopReason.TRAIN) return StopReason.TRAIN;
        if (current == StopReason.SIGNAL || next == StopReason.SIGNAL) return StopReason.SIGNAL;
        return current == StopReason.NONE ? next : current;
    }

    double travel(double distance) {
        return Math.clamp(distance, -reverseTravel, forwardTravel);
    }

    double speed(double requested) {
        return contact ? 0 : Math.clamp(requested, -reverse, forward);
    }
}
