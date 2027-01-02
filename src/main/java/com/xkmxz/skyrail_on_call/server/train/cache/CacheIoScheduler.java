package com.xkmxz.skyrail_on_call.server.train.cache;

import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/** 每个服务端一个串行工作线程。锁只保护队列，磁盘操作在锁外进行。 */
final class CacheIoScheduler {
    enum Priority { READ, WRITE, WARMUP, GEOMETRY, MAINTENANCE }

    interface Job {
        boolean runBatch() throws Exception;
        default void cancel() {}
    }

    private static final class Entry {
        final Job job;
        Priority priority;
        long submitted = System.nanoTime();

        Entry(Job job, Priority priority) {
            this.job = job;
            this.priority = priority;
        }
    }

    private final List<Entry> queue = new ArrayList<>();
    private final ExecutorService worker = Executors.newSingleThreadExecutor(
        Thread.ofPlatform().daemon().name("Skyrail route cache").factory());
    private boolean running;
    private boolean closing;
    private boolean paused = true;
    private boolean maintenanceOnly;
    private int credits;
    private long dropped;
    private long promoted;
    private long batches;
    private long maxWaitNanos;
    private Entry active;
    private long readNanos;
    private long writeNanos;

    synchronized void metrics(java.util.Map<String, Long> values) {
        values.put("queued", (long) queue.size());
        values.put("reads", queue.stream().filter(e -> e.priority == Priority.READ).count());
        values.put("writes", queue.stream().filter(e -> e.priority == Priority.WRITE).count());
        values.put("active", active == null ? 0L : 1L);
        values.put("dropped", dropped);
        values.put("promoted", promoted);
        values.put("batches", batches);
        values.put("waitUs", maxWaitNanos / 1000);
        values.put("readUs", readNanos / 1000);
        values.put("writeUs", writeNanos / 1000);
    }

    synchronized boolean submit(Priority priority, Job job) {
        // 后台最多占一半队列，普通写入也要留出八个前台读取位置。
        int limit = switch (priority) {
            case READ -> 32;
            case WRITE -> 24;
            default -> 16;
        };
        if (closing || queue.size() + (active == null ? 0 : 1) >= limit) {
            dropped++;
            return false;
        }
        queue.add(new Entry(job, priority));
        schedule();
        return true;
    }

    synchronized void promote(Job job, Priority priority) {
        for (var entry : queue) {
            if (entry.job == job && priority.compareTo(entry.priority) < 0) {
                entry.priority = priority;
                entry.submitted = System.nanoTime();
                promoted++;
                schedule();
                return;
            }
        }
    }

    synchronized void beginTick() {
        credits = 0;
        paused = true;
    }

    synchronized void allowBackground(boolean maintenanceOnly) {
        this.maintenanceOnly = maintenanceOnly;
        paused = false;
        credits = com.xkmxz.skyrail_on_call.config.Config.Performance.IO_BATCHES.get();
        schedule();
    }

    synchronized boolean foregroundBusy() {
        return active != null && active.priority.ordinal() <= Priority.WRITE.ordinal()
            || queue.stream().anyMatch(entry -> entry.priority.ordinal() <= Priority.WRITE.ordinal());
    }

    synchronized boolean yieldBackground() {
        return closing || paused || foregroundBusy();
    }

    private void schedule() {
        if (running || closing || queue.isEmpty()) return;
        running = true;
        worker.execute(this::drain);
    }

    private synchronized Entry take() {
        var next = queue.stream()
            .filter(entry -> closing || !maintenanceOnly || entry.priority != Priority.WARMUP && entry.priority != Priority.GEOMETRY)
            .min(Comparator.comparing(entry -> entry.priority)).orElse(null);
        if (next == null || !closing && next.priority.ordinal() >= Priority.WARMUP.ordinal()
            && (paused || credits == 0)) {
            running = false;
            return null;
        }
        queue.remove(next);
        active = next;
        if (next.priority == Priority.READ) {
            maxWaitNanos = Math.max(maxWaitNanos, System.nanoTime() - next.submitted);
        } else if (next.priority.ordinal() >= Priority.WARMUP.ordinal()) {
            credits--;
            batches++;
        }
        return next;
    }

    private void drain() {
        for (Entry entry; (entry = take()) != null;) {
            long start = System.nanoTime();
            boolean resume = false;
            boolean cancel = false;
            try {
                cancel = cancelOnClose(entry);
                if (!cancel) resume = !entry.job.runBatch();
            } catch (Exception failure) {
                cancel = true;
                LogUtils.getLogger().debug("Cache I/O batch failed", failure);
            } finally {
                synchronized (this) {
                    if (!cancel && entry.priority == Priority.READ) readNanos += System.nanoTime() - start;
                    if (!cancel && entry.priority == Priority.WRITE) writeNanos += System.nanoTime() - start;
                    active = null;
                    if (resume) queue.add(entry);
                }
            }
            if (cancel) entry.job.cancel();
        }
    }

    private synchronized boolean cancelOnClose(Entry entry) {
        return closing && entry.priority != Priority.WRITE;
    }

    synchronized String describe() {
        return "queued=" + queue.size() + " active=" + (active == null ? "idle" : active.priority)
            + " dropped=" + dropped + " promoted=" + promoted + " batches=" + batches
            + " maxReadWaitUs=" + maxWaitNanos / 1000 + " paused=" + paused;
    }

    void close() {
        synchronized (this) {
            schedule();
            closing = true;
            worker.shutdown();
        }
        try {
            if (!worker.awaitTermination(2, TimeUnit.SECONDS)) worker.shutdownNow();
        } catch (InterruptedException interrupted) {
            worker.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }
}
