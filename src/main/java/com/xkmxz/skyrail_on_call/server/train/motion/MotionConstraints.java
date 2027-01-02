package com.xkmxz.skyrail_on_call.server.train.motion;

import com.xkmxz.skyrail_on_call.server.train.journey.CallJourney.StopReason;

public final class MotionConstraints {
    public final MotionAuthority authority = new MotionAuthority();
    private double forward = Double.POSITIVE_INFINITY;
    private double reverse = Double.POSITIVE_INFINITY;
    private double forwardTravel = Double.POSITIVE_INFINITY;
    private double reverseTravel = Double.POSITIVE_INFINITY;
    private StopReason forwardStop = StopReason.NONE;
    private StopReason reverseStop = StopReason.NONE;
    private int forwardSources;
    private int reverseSources;
    private int forwardTravelSources;
    private int reverseTravelSources;
    private int participants;
    private boolean contact;
    private double requested = Double.NaN;
    private double requestedTarget = Double.NaN;
    private double finalSpeed;
    private double finalTarget;
    private double wheelRequest;
    private double wheelResult;
    private int wheelSources;

    void request(double speed, double target) {
        requested = speed;
        requestedTarget = target;
    }

    public void finish(double speed, double target) {
        finalSpeed = speed;
        finalTarget = target;
    }

    void contact() {
        contact = true;
        participants |= ConstraintSource.COLLISION.bit();
    }

    private static int winners(double old, double maximum, int sources, ConstraintSource source) {
        if (maximum < old) return source.bit();
        return maximum == old ? sources | source.bit() : sources;
    }

    void limit(int direction, double maximum, StopReason reason, ConstraintSource source) {
        if (maximum == Double.POSITIVE_INFINITY) return;
        participants |= source.bit();
        if (direction > 0) {
            forwardSources = winners(forward, maximum, forwardSources, source);
            forward = Math.min(forward, maximum);
            if (maximum == 0) forwardStop = priority(forwardStop, reason);
        } else {
            reverseSources = winners(reverse, maximum, reverseSources, source);
            reverse = Math.min(reverse, maximum);
            if (maximum == 0) reverseStop = priority(reverseStop, reason);
        }
    }

    void limitTravel(int direction, double maximum, ConstraintSource source) {
        if (direction > 0) {
            forwardTravelSources = winners(forwardTravel, maximum, forwardTravelSources, source);
            forwardTravel = Math.min(forwardTravel, maximum);
        } else {
            reverseTravelSources = winners(reverseTravel, maximum, reverseTravelSources, source);
            reverseTravel = Math.min(reverseTravel, maximum);
        }
    }

    // 单个轮对的裁剪只用于诊断，不能反向限制后续跟随轮。
    void wheel(double requested, double result, int sources) {
        participants |= sources;
        wheelRequest = requested;
        wheelResult = result;
        wheelSources = sources;
    }

    StopReason reason(int direction) {
        if (contact) return StopReason.TRAIN;
        return direction > 0 ? forwardStop : reverseStop;
    }

    public record Direction(double speed, int speedSources, double travel, int travelSources, StopReason reason) {}

    public record Report(MotionSource owner, MotionSource rejected, MotionSource blocker,
                         double requested, double requestedTarget, double speed, double target,
                         Direction forward, Direction reverse, int participants,
                         double wheelRequest, double wheelResult, int wheelSources) {}

    private Direction direction(boolean positive) {
        double maximum = positive ? forward : reverse;
        int sources = positive ? forwardSources : reverseSources;
        if (contact) {
            sources = winners(maximum, 0, sources, ConstraintSource.COLLISION);
            maximum = 0;
        }
        return new Direction(maximum, sources, positive ? forwardTravel : reverseTravel,
            positive ? forwardTravelSources : reverseTravelSources, reason(positive ? 1 : -1));
    }

    public Report report() {
        return new Report(authority.owner(), authority.rejected(), authority.blocker(), requested, requestedTarget,
            finalSpeed, finalTarget, direction(true), direction(false), participants, wheelRequest, wheelResult, wheelSources);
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
