package com.xkmxz.skyrail_on_call.server.train.journey;

import static com.xkmxz.skyrail_on_call.server.train.runtime.TrainRuntime.components;

import com.simibubi.create.content.trains.entity.Train;
import com.simibubi.create.content.trains.entity.TravellingPoint;
import com.xkmxz.skyrail_on_call.server.train.journey.CallJourney.StopReason;
import net.minecraft.world.level.Level;

/** 每刻按行驶方向合并约束。Create 和云轨提交的速度请求只在裁决时生效。 */
public final class MotionResolver {
    private MotionResolver() {}

    private record Intent(double speed, double targetSpeed) {}

    static final class Constraints {
        private double forward = Double.POSITIVE_INFINITY;
        private double reverse = Double.POSITIVE_INFINITY;
        private double forwardTravel = Double.POSITIVE_INFINITY;
        private double reverseTravel = Double.POSITIVE_INFINITY;
        private StopReason forwardStop = StopReason.NONE;
        private StopReason reverseStop = StopReason.NONE;
        private boolean contact;

        private void limit(int direction, double maximum, StopReason reason) {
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

        private double travel(double distance) {
            return Math.clamp(distance, -reverseTravel, forwardTravel);
        }

        private double speed(double requested) {
            return contact ? 0 : Math.clamp(requested, -reverse, forward);
        }
    }

    private static Constraints constraints(Train train) {
        return components().motion.computeIfAbsent(train, ignored -> new Constraints());
    }

    // 导航和巡航限制整车速度。道岔处跟随轮仍需按前轮的实际路线修正间距。
    static void limit(Train train, int direction, double maximum, StopReason reason) {
        constraints(train).limit(direction, Math.max(0, maximum), reason);
    }

    // 车体安全距离还要约束 Create 叠加修正后的轮对位移。
    static void limitMovement(Train train, int direction, double maximum) {
        var limits = constraints(train);
        limits.limit(direction, maximum, StopReason.TRAIN);
        if (direction > 0) limits.forwardTravel = Math.min(limits.forwardTravel, maximum);
        else limits.reverseTravel = Math.min(limits.reverseTravel, maximum);
    }

    static void hold(Train train, StopReason reason) {
        var limits = constraints(train);
        limits.limit(1, 0, reason);
        limits.limit(-1, 0, reason);
        limits.forwardTravel = 0;
        limits.reverseTravel = 0;
    }

    static StopReason stopReason(Train train, int direction) {
        var limits = components().motion.get(train);
        if (limits == null) return StopReason.NONE;
        if (limits.contact) return StopReason.TRAIN;
        return direction > 0 ? limits.forwardStop : limits.reverseStop;
    }

    public static void beforeMovement(Train train, Level level) {
        RailTraffic.limitNavigation(train);
        SignalControl.beforeMovement(train);
        TrainSafety.beforeMovement(train, level);
        apply(train, new Intent(train.speed, train.targetSpeed));
    }

    private static void apply(Train train, Intent request) {
        var limits = components().motion.get(train);
        train.speed = limits == null ? request.speed : limits.speed(request.speed);
        train.targetSpeed = limits == null ? request.targetSpeed : limits.speed(request.targetSpeed);
    }

    public static double restoredSpeed(Train train, double speed) {
        var limits = components().motion.get(train);
        return limits == null ? speed : limits.speed(speed);
    }

    static void drive(Train train, double speed) {
        apply(train, new Intent(speed, speed));
        takeControl(train);
    }

    private static void takeControl(Train train) {
        train.manualTick = true;
        train.manualSteer = TravellingPoint.SteerDirection.NONE;
    }

    static void release(Train train) {
        apply(train, new Intent(train.speed, 0));
        train.manualTick = false;
    }

    static void park(Train train) {
        stop(train);
        takeControl(train);
    }

    public static void stop(Train train) {
        train.speedBeforeStall = null;
        stop(train, StopReason.NONE);
    }

    static void stop(Train train, StopReason reason) {
        hold(train, reason);
        apply(train, new Intent(0, 0));
    }

    static void contact(Train train) {
        // 首节已经移动，剩余车厢仍需按原位移跟随。
        constraints(train).contact = true;
        apply(train, new Intent(0, 0));
    }

    static double limitTravel(Train train, double distance) {
        var limits = components().motion.get(train);
        return limits == null ? distance : limits.travel(distance);
    }

    public static double limitTravel(Train train, TravellingPoint point, double distance, TravellingPoint follow) {
        distance = limitTravel(train, distance);
        if (distance == 0) return 0;
        distance = TrainSafety.limitTravel(train, point, distance, follow);
        return distance == 0 ? 0 : SignalControl.limitTravel(train, point, distance);
    }
}
