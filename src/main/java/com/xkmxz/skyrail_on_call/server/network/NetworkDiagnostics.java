package com.xkmxz.skyrail_on_call.server.network;

import java.util.Arrays;
import java.util.concurrent.TimeUnit;

/** 网络编码线程和服务端主线程共享，仅导出最近 60 个完整秒。 */
public final class NetworkDiagnostics {
    public enum Metric {
        DELIVERIES, BYTES, BOTH, PRIORITY, OVERSIZE, DEADLINE, LOW, CONNECTION, GLOBAL,
        INITIAL, MISSING, VERSION, REFERENCE, SAVINGS, CURSOR, WORLD, CONFIG, RESYNC,
        SENT, WAIT, LONGEST, SAMPLES, ERROR, PATCH, NAV_FULL
    }

    public record Details(long[] values) {
        public long get(Metric metric) { return values[metric.ordinal()]; }
    }

    private final long[][] buckets = new long[61][Metric.values().length];
    private final long[] seconds = new long[61];
    private boolean enabled;

    public synchronized void configure(boolean active) {
        if (enabled != active) Arrays.fill(seconds, Long.MIN_VALUE);
        enabled = active;
    }

    private static long now() {
        return TimeUnit.NANOSECONDS.toSeconds(System.nanoTime());
    }

    private long[] current() {
        long second = now();
        int index = Math.floorMod(second, buckets.length);
        if (seconds[index] != second) {
            seconds[index] = second;
            Arrays.fill(buckets[index], 0);
        }
        return buckets[index];
    }

    public synchronized void count(Metric metric) {
        if (enabled) current()[metric.ordinal()]++;
    }

    synchronized void sent(int wait) {
        if (!enabled) return;
        var row = current();
        row[Metric.SENT.ordinal()]++;
        row[Metric.WAIT.ordinal()] += wait;
        int longest = Metric.LONGEST.ordinal();
        row[longest] = Math.max(row[longest], wait);
    }

    synchronized void estimate(int expected, int actual) {
        if (!enabled || actual <= 0) return;
        var row = current();
        row[Metric.SAMPLES.ordinal()]++;
        row[Metric.ERROR.ordinal()] += Math.abs(expected - (long) actual) * 10000 / actual;
        if (expected < actual) row[Metric.LOW.ordinal()]++;
    }

    public synchronized Details snapshot() {
        if (!enabled) return null;
        long end = now();
        long[] totals = new long[Metric.values().length];
        for (int i = 0; i < buckets.length; i++) {
            if (seconds[i] >= end || seconds[i] < end - 60) continue;
            for (int j = 0; j < totals.length; j++) {
                if (j == Metric.LONGEST.ordinal()) totals[j] = Math.max(totals[j], buckets[i][j]);
                else totals[j] += buckets[i][j];
            }
        }
        return new Details(totals);
    }
}
