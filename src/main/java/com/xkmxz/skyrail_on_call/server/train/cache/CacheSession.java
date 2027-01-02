package com.xkmxz.skyrail_on_call.server.train.cache;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/** 每个逻辑服务端独占，异步任务只持有提交时的会话。 */
public final class CacheSession {
    // 仅工作线程在最终提交时持锁。快速重开存档时，同类缓存的旧提交不能越过新提交。
    private static final Object ROUTES = new Object();
    private static final Object CARRIAGES = new Object();
    private volatile boolean active = true;

    private static Object lock(Path file) {
        return file.getFileName().toString().endsWith(".nbt") ? CARRIAGES : ROUTES;
    }

    public boolean active() {
        return active;
    }

    void expire() {
        active = false;
    }

    public boolean publish(Path temp, Path target) throws IOException {
        synchronized (lock(target)) {
            if (!active) return false;
            Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            return true;
        }
    }

    boolean delete(Path file) throws IOException {
        synchronized (lock(file)) {
            return active && Files.deleteIfExists(file);
        }
    }
}
