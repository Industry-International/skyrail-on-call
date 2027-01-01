package com.xkmxz.skyrail_on_call.server.train.motion;

/** 优先级仅比较驾驶请求。信号、停车和防撞约束对所有来源生效。 */
public enum MotionSource {
    IDLE(0), CRUISE(1), NAVIGATION(2), PASSING(3), PLAYER(4);

    private final int priority;

    MotionSource(int priority) {
        this.priority = priority;
    }

    boolean accepts(MotionSource request) {
        return request.priority >= priority;
    }
}
