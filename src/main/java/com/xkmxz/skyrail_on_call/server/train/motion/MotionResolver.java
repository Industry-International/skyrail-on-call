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
    public static void limit(Train train, int direction, double maximum, StopReason reason, ConstraintSource source) {
        components().motion.require(train).limit(direction, Math.max(0, maximum), reason, source);
    }

    // 车体安全距离还要约束 Create 叠加修正后的轮对位移。
    public static void limitMovement(Train train, int direction, double maximum) {
        var limits = components().motion.require(train);
        limits.limit(direction, maximum, StopReason.TRAIN, ConstraintSource.SAFETY);
        limits.limitTravel(direction, maximum, ConstraintSource.SAFETY);
    }

    public static void hold(Train train, StopReason reason, ConstraintSource source) {
        var limits = components().motion.require(train);
        limits.limit(1, 0, reason, source);
        limits.limit(-1, 0, reason, source);
        limits.limitTravel(1, 0, source);
        limits.limitTravel(-1, 0, source);
    }

    public static StopReason stopReason(Train train, int direction) {
        var limits = components().motion.get(train);
        return limits == null ? StopReason.NONE : limits.reason(direction);
    }

    public static void beforeMovement(Train train, Level level) {
        double requested = train.speed;
        double target = train.targetSpeed;
        var timings = TrainRuntime.timings();
        long start = System.nanoTime();
        RailTraffic.limitNavigation(train);
        start = timings.record(Stage.TRAFFIC, start);
        SignalControl.beforeMovement(train);
        start = timings.record(Stage.SIGNAL, start);
        TrainSafety.beforeMovement(train, level);
        timings.record(Stage.SAFETY, start);
        var source = MotionAuthority.automatic(train, components().navigation);
        if (source != MotionSource.IDLE) components().motion.require(train).authority.claim(source);
        var limits = components().motion.get(train);
        if (limits != null && limits.authority.owner() != MotionSource.PLAYER)
            limits.request(requested, target);
        // Create 已计算当前速度，始终按本刻约束重新限幅，包括玩家接管后的原生输入。
        clamp(train, train.speed, train.targetSpeed);
    }

    private static void clamp(Train train, double speed, double target) {
        var limits = components().motion.get(train);
        train.speed = limits == null ? speed : limits.speed(speed);
        train.targetSpeed = limits == null ? target : limits.speed(target);
    }

    public static double restoredSpeed(Train train, double speed) {
        var limits = components().motion.get(train);
        return limits == null ? speed : limits.speed(speed);
    }

    public static void playerInput(Train train) {
        var limits = components().motion.require(train);
        limits.authority.claim(MotionSource.PLAYER);
        limits.request(train.speed, train.targetSpeed);
        clamp(train, train.speed, train.targetSpeed);
    }

    public static boolean rejects(Train train, MotionSource source) {
        var state = components().motion.get(train);
        if (state != null && !state.authority.owner().accepts(source)) {
            state.authority.reject(source, state.authority.owner());
            return true;
        }
        var automatic = MotionAuthority.automatic(train, components().navigation);
        if (automatic.accepts(source)) return false;
        components().motion.require(train).authority.reject(source, automatic);
        return true;
    }

    private static boolean apply(Train train, MotionIntent request) {
        var automatic = MotionAuthority.automatic(train, components().navigation);
        var limits = components().motion.require(train);
        if (!automatic.accepts(request.source())) {
            limits.authority.reject(request.source(), automatic);
            return false;
        }
        if (!limits.authority.claim(request.source())) return false;
        limits.request(request.speed(), request.targetSpeed());
        clamp(train, request.speed(), request.targetSpeed());
        return true;
    }

    public static void drive(Train train, MotionSource source, double speed) {
        if (apply(train, new MotionIntent(source, speed, speed))) takeControl(train);
    }

    private static void takeControl(Train train) {
        train.manualTick = true;
        train.manualSteer = TravellingPoint.SteerDirection.NONE;
    }

    public static void release(Train train) {
        if (apply(train, new MotionIntent(MotionSource.CRUISE, train.speed, 0))) train.manualTick = false;
    }

    public static void park(Train train, ConstraintSource source) {
        stop(train, source);
        takeControl(train);
    }

    public static void stop(Train train, ConstraintSource source) {
        train.speedBeforeStall = null;
        stop(train, StopReason.NONE, source);
    }

    public static void stop(Train train, StopReason reason, ConstraintSource source) {
        hold(train, reason, source);
        clamp(train, 0, 0);
    }

    public static void contact(Train train) {
        // 首节已经移动，剩余车厢仍需按原位移跟随。
        components().motion.require(train).contact();
        clamp(train, 0, 0);
    }

    public static double limitTravel(Train train, double distance) {
        var limits = components().motion.get(train);
        return limits == null ? distance : limits.travel(distance);
    }

    public static double limitTravel(Train train, TravellingPoint point, double distance, TravellingPoint follow) {
        double allowed = limitTravel(train, distance);
        if (allowed == 0) return 0;
        double safe = TrainSafety.limitTravel(train, point, allowed, follow);
        double result = safe == 0 ? 0 : SignalControl.limitTravel(train, point, safe);
        if (result != allowed) {
            int sources = safe != allowed ? ConstraintSource.SAFETY.bit() : 0;
            if (result != safe) sources |= ConstraintSource.SIGNAL.bit();
            components().motion.require(train).wheel(allowed, result, sources);
        }
        return result;
    }
}
