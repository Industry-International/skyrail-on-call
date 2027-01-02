package com.xkmxz.skyrail_on_call.train.monitor;

import java.lang.management.ManagementFactory;
import java.util.ArrayDeque;
import java.util.List;

public final class MemoryHistory {
    public static final int INTERVAL_SECONDS = 5;
    public static final int CAPACITY = 180 * 60 / INTERVAL_SECONDS + 1;

    public record Sample(long time, long used, long committed, long max, int trains, int previews, int history) {}

    private final ArrayDeque<Sample> samples = new ArrayDeque<>();
    private long lastSample;

    public boolean waitingForInterval() {
        return !samples.isEmpty() && System.nanoTime() - lastSample < INTERVAL_SECONDS * 1_000_000_000L;
    }

    public Sample record(int trains, int previews, int history) {
        lastSample = System.nanoTime();
        long time = System.currentTimeMillis();
        var heap = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage();
        if (!samples.isEmpty() && time <= samples.getLast().time()) samples.clear();
        var sample = new Sample(time, heap.getUsed(), heap.getCommitted(), heap.getMax(), trains, previews, history);
        samples.addLast(sample);
        if (samples.size() > CAPACITY) samples.removeFirst();
        return sample;
    }

    public long base(long cursor) {
        if (samples.isEmpty() || cursor < samples.getFirst().time() || cursor > samples.getLast().time()) return 0;
        return cursor;
    }

    public List<Sample> after(long base) {
        if (samples.isEmpty() || samples.getLast().time() <= base) return List.of();
        return samples.stream().filter(sample -> sample.time() > base).toList();
    }
}
