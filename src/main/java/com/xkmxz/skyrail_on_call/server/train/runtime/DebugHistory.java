package com.xkmxz.skyrail_on_call.server.train.runtime;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.List;

/** 只在逻辑服务端线程记录，随 TrainRuntime 释放，不保留世界或玩家对象。 */
public final class DebugHistory {
    private static final int LIMIT = 2048;
    private final ArrayDeque<String> events = new ArrayDeque<>();
    private long sequence;

    public void record(String category, String detail) {
        if (events.size() == LIMIT) events.removeFirst();
        events.addLast(Instant.now() + " #" + ++sequence + " tick=" + TrainRuntime.timings().ticks()
            + " [" + category + "] " + detail.replace('\n', ' ').replace('\r', ' '));
    }

    public List<String> snapshot() {
        return List.copyOf(events);
    }
}
