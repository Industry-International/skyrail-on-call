package com.xkmxz.skyrail_on_call.server.train.runtime;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.List;

/** 只在逻辑服务端线程记录，随 TrainRuntime 释放，不保留世界或玩家对象。 */
public final class DebugHistory {
    private static final int LIMIT = 2048;
    private record Event(String category, String line) {}
    private final ArrayDeque<Event> events = new ArrayDeque<>();
    private long sequence;

    public void record(String category, String detail) {
        if (events.size() == LIMIT) events.removeFirst();
        events.addLast(new Event(category, Instant.now() + " #" + ++sequence + " tick=" + TrainRuntime.timings().ticks()
            + " [" + category + "] " + detail.replace('\n', ' ').replace('\r', ' ')));
    }

    public List<String> snapshot(String module) {
        return events.stream().filter(event -> switch (module) {
            case "cache" -> event.category.equals("缓存");
            case "routes" -> event.category.equals("缓存") || event.category.equals("进站选路")
                || event.category.equals("轨道探测") || event.category.equals("链式信号");
            case "signals" -> event.category.equals("进站超时") || event.category.equals("进站选路") || event.category.equals("链式信号") || event.category.equals("等灯超时");
            case "network" -> event.category.equals("菜单首包");
            case "gui" -> event.category.equals("菜单首包") || event.category.equals("叫车牌菜单");
            case "dispatch" -> !event.category.equals("菜单首包") && !event.category.equals("叫车牌菜单");
            default -> true;
        }).map(Event::line).toList();
    }
}
