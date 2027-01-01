package com.xkmxz.skyrail_on_call.server.train.physics;

/** 每个驾驶会话独立计算，速度单位为格/秒，加速度单位为格/秒²。 */
final class PhysicsCruiseController {
    private static final double MAX_RPM = 256;
    private static final double MAX_ACCELERATION = 1.6;
    private static final double PROPORTIONAL_GAIN = 3;
    private static final double INTEGRAL_GAIN = 2;
    private static final double TICK_SECONDS = 1.0 / 20;
    private double dragCompensation;

    void reset() {
        dragCompensation = 0;
    }

    float update(double target, double speed, double mass, double forcePerSpeed, double speedPerRpm) {
        if (target <= 0 || mass <= 0 || forcePerSpeed <= 0 || speedPerRpm <= 0) {
            reset();
            return 0;
        }

        // Simurail 的牵引力来自轴目标速度与实速之差。按当前转速余量限制积分，避免饱和。
        double speedHeadroom = Math.max(0, MAX_RPM * speedPerRpm - speed);
        double available = Math.min(MAX_ACCELERATION, speedHeadroom * forcePerSpeed / mass);
        double error = target - speed;
        double proportional = PROPORTIONAL_GAIN * error;
        if (error < 0 || proportional + dragCompensation < available) {
            dragCompensation += INTEGRAL_GAIN * error * TICK_SECONDS;
        }
        dragCompensation = Math.clamp(dragCompensation, 0, available);
        double acceleration = Math.clamp(proportional + dragCompensation, 0, available);
        if (acceleration == 0) return 0;
        double axleTarget = speed + acceleration * mass / forcePerSpeed;
        return (float) Math.min(MAX_RPM, axleTarget / speedPerRpm);
    }
}
