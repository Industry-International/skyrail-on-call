package com.xkmxz.skyrail_on_call.server.train.motion;

import static com.xkmxz.skyrail_on_call.server.train.runtime.TrainRuntime.components;

import com.simibubi.create.content.trains.entity.Train;
import com.simibubi.create.content.trains.entity.TravellingPoint;
import com.xkmxz.skyrail_on_call.server.train.journey.CallJourney.StopReason;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainRuntime;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainTimings.Stage;
import com.xkmxz.skyrail_on_call.server.train.safety.TrainSafety;
import com.xkmxz.skyrail_on_call.server.train.signal.SignalControl;
import com.xkmxz.skyrail_on_call.server.train.traffic.RailTraffic;
import net.minecraft.world.level.Level;

/** 每刻按行驶方向合并约束。Create 和云轨提交的速度请求只在裁决时生效。 */
public final class MotionResolver {
    private MotionResolver() {}

    // 导航和巡航限制整车速度。道岔处跟随轮仍需按前轮的实际路线修正间距。
    public static void limit(Train train, int direction, double maximum, StopReason reason) {
        components().motion.require(train).limit(direction, Math.max(0, maximum), reason);
    }

    // 车体安全距离还要约束 Create 叠加修正后的轮对位移。
    public static void limitMovement(Train train, int direction, double maximum) {
        var limits = components().motion.require(train);
        limits.limit(direction, maximum, StopReason.TRAIN);
        if (direction > 0) limits.forwardTravel = Math.min(limits.forwardTravel, maximum);
        else limits.reverseTravel = Math.min(limits.reverseTravel, maximum);
    }

    public static void hold(Train train, StopReason reason) {
        var limits = components().motion.require(train);
        limits.limit(1, 0, reason);
        limits.limit(-1, 0, reason);
        limits.forwardTravel = 0;
        limits.reverseTravel = 0;
    }

    public static StopReason stopReason(Train train, int direction) {
        var limits = components().motion.get(train);
        if (limits == null) return StopReason.NONE;
        if (limits.contact) return StopReason.TRAIN;
        return direction > 0 ? limits.forwardStop : limits.reverseStop;
    }

    public static void beforeMovement(Train train, Level level) {
        var timings = TrainRuntime.timings();
        long start = System.nanoTime();
        RailTraffic.limitNavigation(train);
        start = timings.record(Stage.TRAFFIC, start);
        SignalControl.beforeMovement(train);
        start = timings.record(Stage.SIGNAL, start);
        TrainSafety.beforeMovement(train, level);
        timings.record(Stage.SAFETY, start);
        apply(train, new MotionIntent(train.speed, train.targetSpeed));
    }

    private static void apply(Train train, MotionIntent request) {
        var limits = components().motion.get(train);
        train.speed = limits == null ? request.speed() : limits.speed(request.speed());
        train.targetSpeed = limits == null ? request.targetSpeed() : limits.speed(request.targetSpeed());
    }

    public static double restoredSpeed(Train train, double speed) {
        var limits = components().motion.get(train);
        return limits == null ? speed : limits.speed(speed);
    }

    public static void drive(Train train, double speed) {
        apply(train, new MotionIntent(speed, speed));
        takeControl(train);
    }

    private static void takeControl(Train train) {
        train.manualTick = true;
        train.manualSteer = TravellingPoint.SteerDirection.NONE;
    }

    public static void release(Train train) {
        apply(train, new MotionIntent(train.speed, 0));
        train.manualTick = false;
    }

    public static void park(Train train) {
        stop(train);
        takeControl(train);
    }

    public static void stop(Train train) {
        train.speedBeforeStall = null;
        stop(train, StopReason.NONE);
    }

    public static void stop(Train train, StopReason reason) {
        hold(train, reason);
        apply(train, new MotionIntent(0, 0));
    }

    public static void contact(Train train) {
        // 首节已经移动，剩余车厢仍需按原位移跟随。
        components().motion.require(train).contact = true;
        apply(train, new MotionIntent(0, 0));
    }

    public static double limitTravel(Train train, double distance) {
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
