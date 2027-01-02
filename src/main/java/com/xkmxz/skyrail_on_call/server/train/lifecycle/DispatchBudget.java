package com.xkmxz.skyrail_on_call.server.train.lifecycle;

import com.xkmxz.skyrail_on_call.config.Config.Performance;

/** 生命周期系统每刻重置。候选和注册复核共享配额，低配额时轮流优先。 */
final class DispatchBudget {
    private long tick;
    private int checks;
    private int samples;
    private long deadline;
    private long spareNanos;
    private long warmupDeadline;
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

    void finishDispatch() {
        spareNanos = Math.max(0, deadline - System.nanoTime());
    }

    void beginWarmup() {
        warmupDeadline = System.nanoTime() + Math.min(spareNanos, Performance.WARMUP_MICROS.get() * 1000L);
    }

    boolean warmupTimeLeft() {
        return System.nanoTime() < warmupDeadline;
    }

    boolean deferCheck() {
        if (!timeLeft() || checks <= (reservePreparation ? 1 : 0)) return true;
        checks--;
        return false;
    }

    boolean deferSample() {
        if (!timeLeft() || samples == 0) return true;
        samples--;
        return false;
    }

    boolean deferPreparation() {
        if (checks == 0) {
            preparationPending = true;
            return true;
        }
        checks--;
        return false;
    }
}
