package com.xkmxz.skyrail_on_call.server.train.lifecycle;

import com.xkmxz.skyrail_on_call.server.train.cache.RouteStorage;
import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.BlockPos;

/** 只统计真实叫车。保存稳定位置，重启后根据当前绑定重新解析站台。 */
final class ApproachHeat {
    record Target(String dimension, long sign, long stop, int side) {}
    private record Score(Target target, int count) {}
    private record History(List<Score> entries) {}

    private final RouteStorage storage;
    private final LinkedHashMap<Target, Integer> counts = new LinkedHashMap<>(128, 0.75f, true);
    private final ArrayDeque<Target> pending = new ArrayDeque<>();
    private RouteStorage.FileKey file;
    private CompletableFuture<History> loading;
    private long refresh;
    private long decayAt = 12_000;
    private boolean dirty;
    private boolean recorded;

    ApproachHeat(RouteStorage storage) {
        this.storage = storage;
    }

    void record(GlobalPos sign, BlockPos stop, int side) {
        add(new Target(sign.dimension().location().toString(), sign.pos().asLong(), stop.asLong(), side), 1);
        dirty = true;
        recorded = true;
    }

    private void add(Target target, int count) {
        counts.merge(target, count, (a, b) -> Math.min(10000, a + b));
        if (counts.size() > 256) counts.pollFirstEntry();
    }

    private List<Score> ranked() {
        return counts.entrySet().stream().map(entry -> new Score(entry.getKey(), entry.getValue()))
            .sorted(Comparator.comparingInt(Score::count).reversed()).limit(128).toList();
    }

    void load() {
        if (file == null) {
            file = storage.key("history", "approach-heat");
            if (file == null) return;
            loading = storage.read(file, History.class, RouteStorage.Source.HISTORY);
        }
        if (loading != null) {
            if (!loading.isDone()) return;
            var history = loading.getNow(null);
            loading = null;
            if (history != null && history.entries != null && history.entries.size() <= 128) {
                for (var entry : history.entries) {
                    if (entry == null || entry.target == null || entry.target.dimension == null
                        || Math.abs(entry.target.side) != 1 || entry.count < 1 || entry.count > 10000) continue;
                    add(entry.target, entry.count);
                }
            }
        }
    }

    Target peek(long tick) {
        if (file == null || loading != null) return null;
        if (pending.isEmpty() && tick >= refresh) {
            refresh = tick + 600;
            var scores = ranked();
            for (var score : scores) if (score.count >= 2) pending.addLast(score.target);
            boolean decay = tick >= decayAt;
            if (decay) {
                decayAt = tick + 12_000;
                dirty |= !counts.isEmpty();
                recorded |= dirty;
                counts.replaceAll((key, value) -> value - Math.max(1, value / 4));
                counts.values().removeIf(value -> value == 0);
            }
            if (dirty) {
                if (storage.write(file, new History(decay ? ranked() : scores), true)) dirty = false;
            }
        }
        return pending.peekFirst();
    }

    void consume() {
        pending.removeFirst();
    }

    void save() {
        // 定期写入可能仍在后台排队。停服时将最新版本提升为正常写入。
        if (!recorded) return;
        load();
        if (file == null || loading != null) return;
        storage.write(file, new History(ranked()));
        dirty = false;
    }

    int queued() {
        return pending.size();
    }
}
