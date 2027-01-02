package com.xkmxz.skyrail_on_call.client.screen;

import com.mojang.logging.LogUtils;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Supplier;

/** 客户端线程提交和关闭，每个地图范围或监测连接独立串行执行。 */
final class ClientCacheIo {
    private final ExecutorService worker;
    private final Set<CompletableFuture<?>> pending = ConcurrentHashMap.newKeySet();
    private volatile boolean closed;

    ClientCacheIo(String name) {
        worker = Executors.newSingleThreadExecutor(Thread.ofPlatform().daemon().name(name).factory());
    }

    boolean active() {
        return !closed;
    }

    int queued() {
        return pending.size();
    }

    <T> CompletableFuture<T> submit(Supplier<T> task) {
        if (closed) return CompletableFuture.completedFuture(null);
        var result = new CompletableFuture<T>();
        pending.add(result);
        worker.execute(() -> {
            try {
                T value = closed ? null : task.get();
                result.complete(closed ? null : value);
            } catch (RuntimeException failure) {
                if (!closed) LogUtils.getLogger().warn("Client cache I/O failed", failure);
                result.complete(null);
            } finally {
                pending.remove(result);
            }
        });
        return result;
    }

    void execute(Runnable task) {
        submit(() -> {
            task.run();
            return null;
        });
    }

    void close() {
        if (closed) return;
        closed = true;
        pending.forEach(result -> result.complete(null));
        pending.clear();
        worker.shutdown();
        if (!worker.isTerminated()) {
            Thread.ofPlatform().daemon().name("Skyrail client cache shutdown").start(worker::shutdownNow);
        }
    }
}
