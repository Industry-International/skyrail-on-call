package com.xkmxz.skyrail_on_call.server.train.motion;

import com.simibubi.create.content.trains.entity.Train;
import com.xkmxz.skyrail_on_call.server.train.component.NavigationComponents;

/** 一个运动周期内允许同一来源更新请求，高优先级接管后低优先级不能重新加速。 */
public final class MotionAuthority {
    private MotionSource owner = MotionSource.IDLE;

    private MotionSource rejected;
    private MotionSource blocker;

    void reject(MotionSource request, MotionSource by) {
        rejected = request;
        blocker = by;
    }

    public MotionSource rejected() {
        return rejected;
    }

    public MotionSource blocker() {
        return blocker;
    }

    public MotionSource owner() {
        return owner;
    }

    boolean claim(MotionSource source) {
        if (!owner.accepts(source)) {
            reject(source, owner);
            return false;
        }
        owner = source;
        return true;
    }

    static MotionSource automatic(Train train, NavigationComponents navigation) {
        var trip = navigation.activeByTrain(train.id);
        if (trip != null && trip.boundTo(train) && trip.isPassing()) return MotionSource.PASSING;
        return train.navigation.destination == null ? MotionSource.IDLE : MotionSource.NAVIGATION;
    }
}
