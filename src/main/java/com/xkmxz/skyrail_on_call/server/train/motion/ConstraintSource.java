package com.xkmxz.skyrail_on_call.server.train.motion;

/** 独立于驾驶控制权。多个来源可以共同给出同一方向的最严上限。 */
public enum ConstraintSource {
    COLLISION, SAFETY, SIGNAL, TRAFFIC, PASSING, STATION, JOURNEY, NAVIGATION,
    TRACK, CRUISE, EMERGENCY, CLAIM, EDIT;

    public int bit() {
        return 1 << ordinal();
    }
}
