package com.xkmxz.skyrail_on_call.cache;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** 跨会话互斥同一目标的修改。遇到旧提交时跳过本次缓存更新，避免阻塞读取队列。 */
public final class CacheFiles {
    private static final Set<Path> BUSY = ConcurrentHashMap.newKeySet();

    @FunctionalInterface
    public interface Mutation {
        boolean run() throws IOException;
    }

    public static boolean busy(Path target) {
        return BUSY.contains(target.toAbsolutePath().normalize());
    }

    public static boolean tryModify(Path target, Mutation mutation) throws IOException {
        Path key = target.toAbsolutePath().normalize();
        if (!BUSY.add(key)) return false;
        try {
            return mutation.run();
        } finally {
            BUSY.remove(key);
        }
    }

    private CacheFiles() {}
}
