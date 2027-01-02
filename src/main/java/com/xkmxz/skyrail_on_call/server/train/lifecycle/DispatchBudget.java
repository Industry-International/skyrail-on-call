package com.xkmxz.skyrail_on_call.server.train.lifecycle;

import com.xkmxz.skyrail_on_call.config.Config.Performance;

/** 生命周期系统每刻重置。候选和注册复核共享配额，低配额时轮流优先。 */
final class DispatchBudget {
    private long tick;
    private int checks;
    private int samples;
    private long deadline;
    private boolean preparationPending;
    private boolean reservePreparation;

    long tick() {
        return tick;
    }

    void beginTick() {
        tick++;
        checks = Performance.CHECKS.get();
        samples = Performance.SAMPLES.get();
        deadline = System.nanoTime() + Performance.DISPATCH_MS.get() * 1_000_000L;
        reservePreparation = preparationPending && !reservePreparation;
        preparationPending = false;
    }

    boolean timeLeft() {
        return System.nanoTime() < deadline;
    }

    boolean check() {
        if (!timeLeft() || checks <= (reservePreparation ? 1 : 0)) return false;
        checks--;
        return true;
    }

    boolean sample() {
        if (!timeLeft() || samples == 0) return false;
        samples--;
        return true;
    }

    boolean prepare() {
        if (checks == 0) {
            preparationPending = true;
            return false;
        }
        checks--;
        return true;
    }
}
