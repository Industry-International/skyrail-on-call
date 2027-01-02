package com.xkmxz.skyrail_on_call.server.train.runtime;

import java.util.Arrays;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import javax.annotation.Nullable;

/** 服务端主线程按预检聚合。多个候选、接驾与后续行程共享一次预检的计数。 */
public final class PreviewTimings {
    public static final int WINDOW = 60;

    public record Metrics(long nanos, long searches, long candidates, long geometryNanos) {}
    public record Report(long requests, Metrics totals, Metrics peaks, long busiestTick, long[] tickPeaks) {}

    private static final class Bucket {
        long second = Long.MIN_VALUE;
        long requests, nanos, searches, candidates, geometry;
        long maxNanos, maxSearches, maxCandidates, maxGeometry;
        long busiestTick, tickPeak;
    }

    private final Bucket[] history = new Bucket[WINDOW + 1];
    private boolean enabled, active;
    private long searches, candidates, geometry;
    private int lastTick;
    private long tickRequests, tickNanos;
    private Bucket current;

    void configure(boolean enabled) {
        if (this.enabled == enabled) return;
        this.enabled = enabled;
        Arrays.fill(history, null);
        current = null;
    }

    private static long now() {
        return TimeUnit.NANOSECONDS.toSeconds(System.nanoTime());
    }

    public <T> T measure(int tick, Supplier<T> calculation) {
        if (!enabled || active) return calculation.get();
        active = true;
        searches = candidates = geometry = 0;
        long start = System.nanoTime();
        try {
            return calculation.get();
        } finally {
            active = false;
            record(tick, System.nanoTime() - start);
        }
    }

    public void candidates(int count) {
        if (active) candidates += count;
    }

    public void search() {
        if (active) searches++;
    }

    public long beginGeometry() {
        return active ? System.nanoTime() : 0;
    }

    public void endGeometry(long start) {
        if (active) geometry += System.nanoTime() - start;
    }

    private void record(int tick, long elapsed) {
        if (current == null || tick != lastTick) {
            lastTick = tick;
            tickRequests = tickNanos = 0;
            long second = now();
            int slot = Math.floorMod(second, history.length);
            current = history[slot];
            if (current == null || current.second != second) {
                current = new Bucket();
                current.second = second;
                history[slot] = current;
            }
        }
        tickRequests++;
        tickNanos += elapsed;
        current.requests++;
        current.nanos += elapsed;
        current.searches += searches;
        current.candidates += candidates;
        current.geometry += geometry;
        current.maxNanos = Math.max(current.maxNanos, elapsed);
        current.maxSearches = Math.max(current.maxSearches, searches);
        current.maxCandidates = Math.max(current.maxCandidates, candidates);
        current.maxGeometry = Math.max(current.maxGeometry, geometry);
        current.busiestTick = Math.max(current.busiestTick, tickRequests);
        current.tickPeak = Math.max(current.tickPeak, tickNanos);
    }

    @Nullable
    public Report snapshot() {
        if (!enabled) return null;
        long[] peaks = new long[WINDOW];
        long first = now() - WINDOW;
        long count = 0, total = 0, paths = 0, targets = 0, curves = 0, busiest = 0;
        long maxTime = 0, maxPaths = 0, maxTargets = 0, maxCurves = 0;
        for (int i = 0; i < WINDOW; i++) {
            var bucket = history[Math.floorMod(first + i, history.length)];
            if (bucket == null || bucket.second != first + i) continue;
            count += bucket.requests;
            total += bucket.nanos;
            paths += bucket.searches;
            targets += bucket.candidates;
            curves += bucket.geometry;
            maxTime = Math.max(maxTime, bucket.maxNanos);
            maxPaths = Math.max(maxPaths, bucket.maxSearches);
            maxTargets = Math.max(maxTargets, bucket.maxCandidates);
            maxCurves = Math.max(maxCurves, bucket.maxGeometry);
            busiest = Math.max(busiest, bucket.busiestTick);
            peaks[i] = bucket.tickPeak;
        }
        return new Report(count, new Metrics(total, paths, targets, curves),
            new Metrics(maxTime, maxPaths, maxTargets, maxCurves), busiest, peaks);
    }
}
