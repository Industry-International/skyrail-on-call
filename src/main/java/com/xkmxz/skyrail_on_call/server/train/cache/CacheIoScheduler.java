package com.xkmxz.skyrail_on_call.server.train.cache;

import com.mojang.logging.LogUtils;
import com.xkmxz.skyrail_on_call.config.Config.Performance;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/** 每条队列一个串行工作线程。锁只保护队列，磁盘操作在锁外进行。 */
final class CacheIoScheduler {
    enum Priority { REROUTE, READ, WRITE, WARMUP, GEOMETRY, MAINTENANCE }

    interface Job {
        boolean runBatch() throws Exception;
        default void cancel() {}
        // 正在执行的任务只结束等待，游标由工作线程释放。
        default void abort() { cancel(); }
        default void abortQueued() { abort(); }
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
    private final ExecutorService worker;
    private final boolean carriage;
    private int readCredits;
    private boolean enabled = true;
    private int sinceMaintenance;

    CacheIoScheduler(boolean carriage) {
        this.carriage = carriage;
        String name = carriage ? "Skyrail carriage cache" : "Skyrail route cache";
        worker = Executors.newSingleThreadExecutor(Thread.ofPlatform().daemon().name(name).factory());
    }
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
        values.merge("queued", (long) queue.size(), Long::sum);
        values.merge("reads", queue.stream().filter(e -> e.priority.compareTo(Priority.READ) <= 0).count(), Long::sum);
        values.merge("writes", queue.stream().filter(e -> e.priority == Priority.WRITE).count(), Long::sum);
        values.merge("active", active == null ? 0L : 1L, Long::sum);
        values.merge("dropped", dropped, Long::sum);
        values.merge("promoted", promoted, Long::sum);
        values.merge("batches", batches, Long::sum);
        values.put(carriage ? "carWaitUs" : "waitUs", maxWaitNanos / 1000);
        values.put(carriage ? "carReadUs" : "readUs", readNanos / 1000);
        values.put(carriage ? "carWriteUs" : "writeUs", writeNanos / 1000);
    }

    synchronized boolean submit(Priority priority, Job job) {
        // 后台最多占一半队列，普通写入也要留出八个前台读取位置。
        int limit = switch (priority) {
            case REROUTE -> 32;
            case READ -> carriage ? 32 : 28;
            case WRITE -> carriage ? 15 : 24;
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
        if (carriage) {
            enabled = Performance.CARRIAGE_FILES.get() > 0;
            readCredits = Performance.CARRIAGE_READS.get();
        } else {
            enabled = Performance.DISK_MB.get() > 0;
        }
        if (carriage || !enabled) schedule();
    }

    synchronized void allowBackground(boolean maintenanceOnly) {
        this.maintenanceOnly = maintenanceOnly;
        paused = false;
        credits = carriage ? 1 : Performance.IO_BATCHES.get();
        schedule();
    }

    synchronized boolean foregroundBusy() {
        return active != null && active.priority.ordinal() <= Priority.WRITE.ordinal()
            || queue.stream().anyMatch(entry -> entry.priority.ordinal() <= Priority.WRITE.ordinal());
    }

    synchronized boolean closing() {
        return closing;
    }

    synchronized boolean yieldBackground() {
        return closing || paused || !carriage && foregroundBusy();
    }

    private void schedule() {
        if (running || closing || queue.isEmpty()) return;
        running = true;
        worker.execute(this::drain);
    }

    private boolean eligible(Entry entry) {
        if (closing || !enabled) return true;
        if (entry.priority.compareTo(Priority.READ) <= 0) return !carriage || readCredits > 0;
        if (!carriage && entry.priority == Priority.WRITE) return true;
        if (maintenanceOnly && (entry.priority == Priority.WARMUP || entry.priority == Priority.GEOMETRY)) return false;
        return !paused && credits > 0;
    }

    private int rank(Entry entry) {
        if (entry.priority == Priority.MAINTENANCE && sinceMaintenance >= 4) return Priority.WRITE.ordinal() * 2 - 1;
        return entry.priority.ordinal() * 2;
    }

    private synchronized Entry take() {
        var next = queue.stream().filter(this::eligible).min(Comparator.comparingInt(this::rank)).orElse(null);
        if (next == null) {
            running = false;
            return null;
        }
        queue.remove(next);
        active = next;
        if (next.priority.compareTo(Priority.READ) <= 0) {
            if (carriage) readCredits--;
            maxWaitNanos = Math.max(maxWaitNanos, System.nanoTime() - next.submitted);
        } else if (carriage || next.priority != Priority.WRITE) {
            sinceMaintenance = next.priority == Priority.MAINTENANCE ? 0 : Math.min(4, sinceMaintenance + 1);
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
                    if (!cancel && entry.priority.compareTo(Priority.READ) <= 0) readNanos += System.nanoTime() - start;
                    if (!cancel && entry.priority == Priority.WRITE) writeNanos += System.nanoTime() - start;
                    active = null;
                    if (resume && closing) cancel = true;
                    else if (resume) queue.add(entry);
                }
            }
            if (cancel) entry.job.cancel();
        }
    }

    private synchronized boolean cancelOnClose(Entry entry) {
        return !enabled || closing && entry.priority != Priority.WRITE;
    }

    synchronized String describe() {
        return "queued=" + queue.size() + " active=" + (active == null ? "idle" : active.priority)
            + " dropped=" + dropped + " promoted=" + promoted + " batches=" + batches
            + " maxReadWaitUs=" + maxWaitNanos / 1000 + " paused=" + paused;
    }

    void beginClose() {
        List<Entry> abandoned;
        synchronized (this) {
            abandoned = queue.stream().filter(entry -> entry.priority != Priority.WRITE).toList();
            queue.removeAll(abandoned);
            schedule();
            closing = true;
            worker.shutdown();
        }
        // 取消可能完成 Future，回调必须在队列锁外执行。
        for (var entry : abandoned) entry.job.abortQueued();
    }

    void await(long deadline) {
        try {
            if (!worker.awaitTermination(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS)) {
                LogUtils.getLogger().warn("Timed out draining {} cache: {}", carriage ? "carriage" : "route", describe());
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    void abortRemaining() {
        List<Entry> remaining;
        Entry executing;
        synchronized (this) {
            remaining = List.copyOf(queue);
            queue.clear();
            executing = active;
        }
        if (executing != null) executing.job.abort();
        for (var entry : remaining) entry.job.abortQueued();
        // 中断阻塞 I/O 时可能同步关闭通道。
        if (!worker.isTerminated()) {
            Thread.ofPlatform().daemon().name("Skyrail cache shutdown").start(worker::shutdownNow);
        }
    }
}
