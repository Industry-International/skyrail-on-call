package com.xkmxz.skyrail_on_call.server.train.cache;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileTime;
import java.util.concurrent.atomic.AtomicLong;

/** 每个逻辑服务端独占，异步任务只持有提交时的会话。 */
public final class CacheSession {
    // TrainRuntime 同一时刻只管理一个服务端。切换代次无需等待阻塞中的文件操作。
    private static final AtomicLong CURRENT = new AtomicLong();
    private final long generation = CURRENT.incrementAndGet();
    // 所有代次共用提交锁，已进入系统调用的旧修改必须先于新提交结束。
    private static final Object ROUTES = new Object();
    private static final Object CARRIAGES = new Object();
    private volatile boolean expired;

    CacheSession() {}

    long generation() {
        return generation;
    }

    private static Object lock(Path file) {
        return file.getFileName().toString().endsWith(".nbt") ? CARRIAGES : ROUTES;
    }

    public boolean active() {
        return !expired && CURRENT.get() == generation;
    }

    void expire() {
        expired = true;
    }

    public boolean publish(Path temp, Path target) throws IOException {
        synchronized (lock(target)) {
            if (!active()) return false;
            Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            return true;
        }
    }

    boolean delete(Path file, long scannedTime, long scannedBytes) throws IOException {
        synchronized (lock(file)) {
            if (!active() || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)
                || Files.getLastModifiedTime(file).toMillis() != scannedTime || Files.size(file) != scannedBytes)
                return false;
            return active() && Files.deleteIfExists(file);
        }
    }

    public Path migrate(Path legacy, Path target) {
        synchronized (lock(target)) {
            if (!active() || Files.exists(target) || !Files.isRegularFile(legacy, LinkOption.NOFOLLOW_LINKS))
                return target;
            try {
                if (!active()) return target;
                return Files.move(legacy, target);
            } catch (IOException ignored) {
                return Files.exists(target) ? target : legacy;
            }
        }
    }

    public void touch(Path file) {
        synchronized (lock(file)) {
            if (!active()) return;
            try {
                Files.setLastModifiedTime(file, FileTime.fromMillis(System.currentTimeMillis()));
            } catch (IOException ignored) {
                // 只读缓存仍可复用。
            }
        }
    }
}
