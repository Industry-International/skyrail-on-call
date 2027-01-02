package com.xkmxz.skyrail_on_call.server.train.traffic;

import com.simibubi.create.content.trains.entity.Train;
import com.xkmxz.skyrail_on_call.server.train.traffic.RailTraffic.Route;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.function.LongConsumer;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

public final class RouteIndex {
    private static final int MAX_CELLS = 256;
    private final Map<Train, Route> routes = new LinkedHashMap<>();
    private final Map<ResourceKey<Level>, Region> regions = new HashMap<>();

    private static final class Region {
        final Long2ObjectOpenHashMap<Set<Train>> cells = new Long2ObjectOpenHashMap<>();
        final Set<Train> oversized = new HashSet<>();

        boolean collect(Bounds bounds, Set<Train> matches, int threshold) {
            for (int x = bounds.minX; x <= bounds.maxX; x++) {
                for (int z = bounds.minZ; z <= bounds.maxZ; z++) {
                    var bucket = cells.get(BlockPos.asLong(x, 0, z));
                    if (bucket == null) continue;
                    if (bucket.size() >= threshold) return false;
                    matches.addAll(bucket);
                    if (matches.size() >= threshold) return false;
                }
            }
            return true;
        }
    }

    private long sequence;
    private long meetingCursor;
    private long queries;
    private long candidates;
    private long possible;

    private record Bounds(int minX, int maxX, int minZ, int maxZ) {
        static Bounds of(double minX, double maxX, double minZ, double maxZ) {
            return new Bounds(cell(minX), cell(maxX), cell(minZ), cell(maxZ));
        }

        private static int cell(double value) {
            return (int) Math.floor(value) >> 6;
        }

        boolean oversized() {
            return (long) (maxX - minX + 1) * (maxZ - minZ + 1) > MAX_CELLS;
        }

        void visit(LongConsumer visitor) {
            for (int x = minX; x <= maxX; x++) {
                for (int z = minZ; z <= maxZ; z++) visitor.accept(BlockPos.asLong(x, 0, z));
            }
        }
    }

    boolean small() {
        return routes.size() <= 16;
    }

    public Route get(Train train) {
        return routes.get(train);
    }

    public boolean containsKey(Train train) {
        return routes.containsKey(train);
    }

    // 用登记序号轮转，撤销或替换路线后无需保留旧列车引用。
    List<Train> meetingOrder() {
        var ordered = new ArrayList<>(routes.keySet());
        int first = 0;
        while (first < ordered.size() && routes.get(ordered.get(first)).order < meetingCursor) first++;
        java.util.Collections.rotate(ordered, -first);
        return ordered;
    }

    void meetingChecked(Route route) {
        meetingCursor = route.order + 1;
    }

    public void put(Train train, Route route) {
        var old = routes.put(train, route);
        route.order = old == null ? sequence++ : old.order;
        if (old != null && old.dimension == route.dimension && !old.path.isEmpty() && !route.path.isEmpty()
            && Bounds.of(old.minX, old.maxX, old.minZ, old.maxZ)
                .equals(Bounds.of(route.minX, route.maxX, route.minZ, route.maxZ))) return;
        if (old != null) unindex(train, old);
        if (route.path.isEmpty()) return;
        var bounds = Bounds.of(route.minX, route.maxX, route.minZ, route.maxZ);
        var region = regions.computeIfAbsent(route.dimension, ignored -> new Region());
        if (bounds.oversized()) region.oversized.add(train);
        else bounds.visit(key -> region.cells.computeIfAbsent(key, ignored -> new HashSet<>()).add(train));
    }

    private void unindex(Train train, Route route) {
        if (route.path.isEmpty()) return;
        var region = regions.get(route.dimension);
        if (!region.oversized.remove(train)) {
            Bounds.of(route.minX, route.maxX, route.minZ, route.maxZ).visit(key -> {
                var bucket = region.cells.get(key);
                bucket.remove(train);
                if (bucket.isEmpty()) region.cells.remove(key);
            });
        }
        if (region.cells.isEmpty() && region.oversized.isEmpty()) regions.remove(route.dimension);
    }

    public void remove(Train train) {
        var route = routes.remove(train);
        if (route != null) unindex(train, route);
    }

    void removeIf(BiPredicate<Train, Route> predicate) {
        routes.entrySet().removeIf(entry -> {
            if (!predicate.test(entry.getKey(), entry.getValue())) return false;
            unindex(entry.getKey(), entry.getValue());
            return true;
        });
    }

    Iterable<Train> nearby(Route route, Set<Train> yielding) {
        return nearby(route.dimension, route.minX, route.maxX, route.minY, route.maxY, route.minZ, route.maxZ, yielding);
    }

    Iterable<Train> nearby(ResourceKey<Level> dimension, List<Vec3> path) {
        double minY = Double.POSITIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY;
        double minX = Double.POSITIVE_INFINITY, minZ = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;
        for (var point : path) {
            minX = Math.min(minX, point.x);
            maxX = Math.max(maxX, point.x);
            minY = Math.min(minY, point.y);
            maxY = Math.max(maxY, point.y);
            minZ = Math.min(minZ, point.z);
            maxZ = Math.max(maxZ, point.z);
        }
        return nearby(dimension, minX, maxX, minY, maxY, minZ, maxZ, Set.of());
    }

    Iterable<Train> nearby(ResourceKey<Level> dimension, double minX, double maxX,
                                   double minY, double maxY, double minZ, double maxZ, Set<Train> yielding) {
        queries++;
        possible += routes.size();
        var bounds = Bounds.of(minX - 2.5, maxX + 2.5, minZ - 2.5, maxZ + 2.5);
        var region = regions.get(dimension);
        if (region == null && yielding.isEmpty()) return List.of();
        var registered = routes.keySet();
        Set<Train> pool = registered;
        if (!small() && !bounds.oversized() && region != null && region.oversized.size() < routes.size() / 2) {
            // 候选密集时直接按登记顺序过滤，省去大集合的合并和排序。
            int threshold = routes.size() / 2;
            var matches = new HashSet<>(yielding);
            matches.addAll(region.oversized);
            if (region.collect(bounds, matches, threshold)) pool = matches;
        }
        var ordered = new ArrayList<Train>();
        for (var train : pool) {
            var route = routes.get(train);
            if (route == null || route.dimension != dimension) continue;
            // 远车仍需参与撤销让行，不能被包围盒过滤。
            if (yielding.contains(train) || route.minX <= maxX + 2.5 && route.maxX + 2.5 >= minX
                && route.minY <= maxY + 2.5 && route.maxY + 2.5 >= minY
                && route.minZ <= maxZ + 2.5 && route.maxZ + 2.5 >= minZ) ordered.add(train);
        }
        if (pool != registered) ordered.sort(Comparator.comparingLong(train -> routes.get(train).order));
        candidates += ordered.size();
        return ordered;
    }

    public record Statistics(long queries, long candidates, long possible) {}

    public Statistics statistics() {
        return new Statistics(queries, candidates, possible);
    }
}
