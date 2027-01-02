package com.xkmxz.skyrail_on_call.server.train.cache;

import com.xkmxz.skyrail_on_call.cache.CacheFiles;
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
    private volatile boolean expired;

    CacheSession() {}

    long generation() {
        return generation;
    }

    public boolean active() {
        return !expired && CURRENT.get() == generation;
    }

    void expire() {
        expired = true;
    }

    public boolean publish(Path temp, Path target) throws IOException {
        return CacheFiles.tryModify(target, () -> {
            if (!active()) return false;
            Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            return true;
        });
    }

    boolean delete(Path file, long scannedTime, long scannedBytes) throws IOException {
        return CacheFiles.tryModify(file, () -> {
            if (!active() || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)
                || Files.getLastModifiedTime(file).toMillis() != scannedTime || Files.size(file) != scannedBytes)
                return false;
            return active() && Files.deleteIfExists(file);
        });
    }

    public Path migrate(Path legacy, Path target) {
        if (!active() || Files.exists(target) || !Files.isRegularFile(legacy, LinkOption.NOFOLLOW_LINKS))
            return target;
        try {
            CacheFiles.tryModify(target, () -> {
                if (!active()) return false;
                Files.move(legacy, target);
                return true;
            });
            return target;
        } catch (IOException ignored) {
            return Files.exists(target) ? target : legacy;
        }
    }

    public void touch(Path file) {
        try {
            CacheFiles.tryModify(file, () -> {
                if (!active()) return false;
                Files.setLastModifiedTime(file, FileTime.fromMillis(System.currentTimeMillis()));
                return true;
            });
        } catch (IOException ignored) {
            // 只读缓存仍可复用。
        }
    }
}
