package com.xkmxz.skyrail_on_call.server.train.safety;

import com.simibubi.create.content.trains.entity.Train;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainActivity;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainIdentity;

/** 防撞资格与驾驶方式独立。主动预判和碰撞拦截分别读取各自的配置开关。 */
public final class TrainProtection {
    private TrainProtection() {}

    public static boolean isProtected(Train train) {
        return TrainActivity.onTrack(train) && (TrainIdentity.of(train).isManaged() || automaticJourney(train));
    }

    static boolean protectsPair(Train first, Train second) {
        return isProtected(first) || isProtected(second);
    }

    private static boolean automaticJourney(Train train) {
        return TrainActivity.isNavigating(train) || TrainActivity.isApproaching(train);
    }

    // 自动驾驶保持停车，手动接管后允许沿碰撞的反方向退出。
    public static boolean holdContact(Train train) {
        return automaticJourney(train) && !TrainActivity.hasDriver(train);
    }
}
