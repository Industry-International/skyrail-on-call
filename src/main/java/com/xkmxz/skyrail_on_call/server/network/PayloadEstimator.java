package com.xkmxz.skyrail_on_call.server.network;

import com.xkmxz.skyrail_on_call.config.Config;
import java.util.Arrays;

/** 每次广播只取第一个成功编码的样本，避免在线人数改变样本权重。 */
public final class PayloadEstimator {
    private static final class Samples {
        private int[] sizes = new int[0];
        private int next;
        private int count;
        private double average;
        private int p90;

        synchronized void record(int size, int window) {
            if (sizes.length != window) {
                sizes = new int[window];
                next = count = 0;
            }
            average = count == 0 ? size : average * 0.8 + size * 0.2;
            sizes[next] = size;
            next = (next + 1) % window;
            count = Math.min(window, count + 1);
            int[] sorted = Arrays.copyOf(sizes, count);
            Arrays.sort(sorted);
            p90 = sorted[(count * 9 - 1) / 10];
        }

        synchronized int estimate(int fallback) {
            if (count == 0 || !Config.runtime(Config.ESTIMATOR_ENABLED)) return fallback;
            return (int) Math.ceil(Math.max(average, p90) * (1 + Config.runtime(Config.ESTIMATOR_MARGIN) / 100.0));
        }
    }

    private final Samples[] groups = new Samples[5];

    private int window = -1;

    public void configure() {
        int next = Config.runtime(Config.ESTIMATOR_ENABLED) ? Config.runtime(Config.ESTIMATOR_WINDOW) : 0;
        if (window == next) return;
        window = next;
        // 已发送载荷的编码回调只持有上一组样本，不会重置新窗口。
        Arrays.setAll(groups, i -> new Samples());
    }

    public PayloadEstimator() {
        Arrays.setAll(groups, i -> new Samples());
    }

    private Samples group(int cars) {
        if (cars == 0) return groups[0];
        if (cars <= 2) return groups[1];
        if (cars <= 5) return groups[2];
        return groups[cars <= 10 ? 3 : 4];
    }

    public int estimate(int cars) {
        return group(cars).estimate(cars == 0 ? 16 : 4096);
    }

    public java.util.function.IntConsumer feedback(int cars, int estimate, NetworkDiagnostics diagnostics) {
        var samples = group(cars);
        int sampleWindow = window;
        var received = new java.util.concurrent.atomic.AtomicBoolean();
        return size -> {
            if (!received.compareAndSet(false, true)) return;
            if (sampleWindow > 0) samples.record(size, sampleWindow);
            diagnostics.estimate(estimate, size);
        };
    }
}
