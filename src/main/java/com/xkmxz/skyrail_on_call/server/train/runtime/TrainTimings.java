package com.xkmxz.skyrail_on_call.server.train.runtime;

import java.util.Arrays;

public final class TrainTimings {
    private static final int WINDOW = 1200;
    public enum Stage { INDEX, TRAFFIC, SIGNAL, SAFETY, LIFECYCLE, DISPATCH, NAVIGATION, DRIVING, STATION, PHYSICS, BODY_VERIFY }

    private final long[] current = new long[Stage.values().length];
    private final long[] total = new long[current.length];
    private final long[] peak = new long[current.length];
    private final long[][] samples = new long[current.length][WINDOW];
    private long ticks;
    public final PreviewTimings previews = new PreviewTimings();
    private final PerformanceHistory history = new PerformanceHistory();

    public PerformanceHistory history() {
        return history;
    }

    public long record(Stage stage, long start) {
        long now = System.nanoTime();
        current[stage.ordinal()] += now - start;
        return now;
    }

    void finishTick(TrainIndex index) {
        history.record(current, index);
        int slot = (int) (ticks++ % WINDOW);
        for (int i = 0; i < current.length; i++) {
            samples[i][slot] = current[i];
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

    public record Window(int count, double average, double p95, double p99) {}

    // 只在查询命令中排序，采样路径使用固定大小环形数组。
    public Window recent(Stage stage) {
        int count = (int) Math.min(ticks, WINDOW);
        if (count == 0) return new Window(0, 0, 0, 0);
        var values = Arrays.copyOf(samples[stage.ordinal()], count);
        Arrays.sort(values);
        double average = Arrays.stream(values).average().orElseThrow();
        return new Window(count, average / 1000, values[(95 * count - 1) / 100] / 1000.0,
            values[(99 * count - 1) / 100] / 1000.0);
    }
}
