package com.xkmxz.skyrail_on_call.server.train.cache;

import java.util.LinkedHashMap;
import java.util.function.IntSupplier;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import java.util.function.ToIntFunction;
import javax.annotation.Nullable;

/** 按访问顺序淘汰。容量单位由各模块定义，0 关闭缓存。 */
public final class MemoryCache<K, V> {
    public record Stats(int entries, int weight, int capacity, long hits, long misses, long evictions, long invalidations) {}
    private record Entry<V>(V value, int weight, long touched) {}

    private final LinkedHashMap<K, Entry<V>> entries = new LinkedHashMap<>();
    private final LongSupplier tick;
    private final IntSupplier capacity;
    private final long idleTicks;
    private final ToIntFunction<V> weigh;
    private int weight;
    private long hits;
    private long misses;
    private long evictions;
    private long invalidations;
    private final String name;
    private Predicate<V> validator = value -> true;

    public void validateWith(Predicate<V> validator) {
        this.validator = validator;
    }

    public boolean peekValid(K key) {
        return lookup(key, false) != null;
    }

    public boolean putIfSpace(K key, V value) {
        int available = capacity.getAsInt() - weight;
        if (entries.containsKey(key) || Math.max(1, weigh.applyAsInt(value)) > available) return false;
        put(key, value);
        return true;
    }

    MemoryCache(String name, LongSupplier tick, IntSupplier capacity, long idleTicks, ToIntFunction<V> weigh) {
        this.name = name;
        this.tick = tick;
        this.capacity = capacity;
        this.idleTicks = idleTicks;
        this.weigh = weigh;
    }

    @Nullable
    public V get(K key) {
        return get(key, value -> true);
    }

    public V get(K key, Predicate<V> matches) {
        var value = lookup(key, true);
        if (value != null && !matches.test(value)) {
            invalidate(key);
            invalid("预检条件或有效期变化");
            value = null;
        }
        if (value == null) misses++;
        else hits++;
        return value;
    }

    @Nullable
    private V lookup(K key, boolean touch) {
        var entry = entries.get(key);
        long now = tick.getAsLong();
        if (entry != null && !validator.test(entry.value)) {
            invalidate(key);
            invalid("轨道依赖失效");
            return null;
        }
        if (entry == null || now - entry.touched >= idleTicks || entry.weight > capacity.getAsInt()) {
            if (entry != null) {
                invalidate(key);
                evictions++;
            }
            return null;
        }
        if (touch) entries.putLast(key, new Entry<>(entry.value, entry.weight, now));
        return entry.value;
    }

    public void put(K key, V value) {
        invalidate(key);
        int limit = capacity.getAsInt();
        // 缩容积压只由刻末预算消化，同键旧值仍须失效。
        if (weight > limit) return;
        int cost = Math.max(1, weigh.applyAsInt(value));
        if (cost > limit) return;
        // 大条目不能在一次插入中触发整表清理。
        int remaining = 16;
        while (weight > limit - cost && remaining-- > 0) evict();
        if (weight > limit - cost) return;
        entries.put(key, new Entry<>(value, cost, tick.getAsLong()));
        weight += cost;
    }

    public void invalidate(K key) {
        var previous = entries.remove(key);
        if (previous != null) weight -= previous.weight;
    }

    public void invalidateIf(Predicate<K> matches) {
        var iterator = entries.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            if (!matches.test(entry.getKey())) continue;
            weight -= entry.getValue().weight;
            iterator.remove();
            invalidations++;
        }
    }

    private void invalid(String reason) {
        invalidations++;
        com.xkmxz.skyrail_on_call.server.train.runtime.TrainRuntime.debug().record("缓存", name + " " + reason);
    }

    private void evict() {
        weight -= entries.pollFirstEntry().getValue().weight;
        evictions++;
    }

    int trim(int budget) {
        int removed = 0;
        while (!entries.isEmpty() && removed < budget) {
            if (weight <= capacity.getAsInt() && tick.getAsLong() - entries.firstEntry().getValue().touched < idleTicks) break;
            evict();
            removed++;
        }
        return removed;
    }

    public Stats stats() {
        return new Stats(entries.size(), weight, capacity.getAsInt(), hits, misses, evictions, invalidations);
    }

    public void clear() {
        invalidations += entries.size();
        entries.clear();
        weight = 0;
    }
}
