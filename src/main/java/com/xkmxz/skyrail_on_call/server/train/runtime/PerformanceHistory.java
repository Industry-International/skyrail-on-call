package com.xkmxz.skyrail_on_call.server.train.runtime;

import com.xkmxz.skyrail_on_call.config.Config;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainTimings.Stage;
import java.util.ArrayDeque;
import java.util.List;
import java.util.WeakHashMap;
import net.minecraft.server.level.ServerPlayer;

/** 只消费本刻的计时，不重置文字查询的累计值或滑动窗口。 */
public final class PerformanceHistory {
    public static final int TOTAL = Stage.values().length;
    public static final int SERIES = TOTAL + 1;

    public record Sample(long time, int trains, int temporary, float[] means, float[] peaks,
                         float up, float down) {
        public boolean hasTraffic() {
            return up >= 0 && down >= 0;
        }
    }

    private final ArrayDeque<Sample> samples = new ArrayDeque<>();
    private final long[] sums = new long[SERIES];
    private final long[] peaks = new long[SERIES];
    private final WeakHashMap<ServerPlayer, Long> requests = new WeakHashMap<>();
    private long nextConfigCheck;
    private long started;
    private int ticks;
    private int mask;
    private int seconds;
    private int capacity;

    void logout(ServerPlayer player) {
        requests.remove(player);
    }

    public boolean shouldThrottle(ServerPlayer player) {
        long now = System.nanoTime();
        Long previous = requests.get(player);
        if (previous != null && now - previous < 500_000_000L) return true;
        requests.put(player, now);
        return false;
    }

    public int mask() {
        return mask;
    }

    public int seconds() {
        return seconds;
    }

    // 时钟回退后，首个请求可能早于下一次采样。
    public void discardFutureHistory(long now) {
        if (!samples.isEmpty() && samples.getLast().time() > now) samples.clear();
    }

    public boolean containsSample(long time) {
        if (samples.isEmpty() || time < samples.getFirst().time() || time > samples.getLast().time()) return false;
        return samples.getLast().time() == time || samples.stream().anyMatch(sample -> sample.time() == time);
    }

    public List<Sample> since(long time) {
        if (samples.isEmpty() || samples.getLast().time() <= time) return List.of();
        return samples.stream().filter(sample -> sample.time() > time).toList();
    }

    void record(long[] current, TrainIndex index) {
        long now = System.nanoTime();
        if (seconds == 0 || now - nextConfigCheck >= 0) {
            configure(now);
            nextConfigCheck = now + 1_000_000_000L;
        }
        if (mask == 0) return;
        ticks++;
        long combined = 0;
        for (int i = 0; i < TOTAL; i++) {
            if ((mask & (1 << i)) == 0) continue;
            sums[i] += current[i];
            peaks[i] = Math.max(peaks[i], current[i]);
            // 车体复核嵌套在调用方的计时中，仅作为明细展示。
            if (i != Stage.BODY_VERIFY.ordinal()) combined += current[i];
        }
        if (mask == ((1 << TOTAL) | (1 << Stage.BODY_VERIFY.ordinal()))) combined = current[Stage.BODY_VERIFY.ordinal()];
        sums[TOTAL] += combined;
        peaks[TOTAL] = Math.max(peaks[TOTAL], combined);
        if (now - started < seconds * 1_000_000_000L) return;

        float[] mean = new float[SERIES];
        float[] peak = new float[SERIES];
        for (int i = 0; i < SERIES; i++) {
            mean[i] = sums[i] / (ticks * 1000f);
            peak[i] = peaks[i] / 1000f;
        }
        var stats = index.statistics();
        long time = System.currentTimeMillis();
        if (!samples.isEmpty() && time <= samples.getLast().time()) samples.clear();
        var rates = TrainRuntime.traffic().finishInterval(now - started);
        samples.addLast(new Sample(time, stats.trains(), stats.temporary(), mean, peak, rates.up(), rates.down()));
        if (samples.size() > capacity) samples.removeFirst();
        reset(now);
    }

    private void configure(long now) {
        int enabled = Config.monitoredStages();
        if (enabled != 0) enabled |= 1 << TOTAL;
        int interval = Config.SAMPLE_SECONDS.get();
        capacity = Config.HISTORY_SIZE.get();
        if (mask != enabled || seconds != interval) {
            mask = enabled;
            seconds = interval;
            samples.clear();
            TrainRuntime.traffic().finishInterval(0);
            reset(now);
        }
        while (samples.size() > capacity) samples.removeFirst();
    }

    private void reset(long now) {
        started = now;
        ticks = 0;
        java.util.Arrays.fill(sums, 0);
        java.util.Arrays.fill(peaks, 0);
    }
}
