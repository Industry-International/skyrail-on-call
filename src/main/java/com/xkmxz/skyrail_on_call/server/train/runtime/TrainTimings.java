package com.xkmxz.skyrail_on_call.server.train.runtime;

public final class TrainTimings {
    public enum Stage { INDEX, TRAFFIC, SIGNAL, SAFETY, LIFECYCLE, DISPATCH, NAVIGATION, DRIVING, STATION }

    private final long[] current = new long[Stage.values().length];
    private final long[] total = new long[current.length];
    private final long[] peak = new long[current.length];
    private long ticks;

    public long record(Stage stage, long start) {
        long now = System.nanoTime();
        current[stage.ordinal()] += now - start;
        return now;
    }

    void finishTick() {
        ticks++;
        for (int i = 0; i < current.length; i++) {
            total[i] += current[i];
            peak[i] = Math.max(peak[i], current[i]);
            current[i] = 0;
        }
    }

    public long ticks() {
        return ticks;
    }

    public double averageMicros(Stage stage) {
        return ticks == 0 ? 0 : total[stage.ordinal()] / (ticks * 1000.0);
    }

    public double peakMicros(Stage stage) {
        return peak[stage.ordinal()] / 1000.0;
    }
}
