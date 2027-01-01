package com.xkmxz.skyrail_on_call.server.train.traffic;

import com.simibubi.create.content.trains.entity.Train;
import com.xkmxz.skyrail_on_call.server.train.traffic.RailTraffic.Route;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.ArrayList;
import java.util.Comparator;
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
    private final Long2ObjectOpenHashMap<Set<Train>> cells = new Long2ObjectOpenHashMap<>();
    private final Set<Train> oversized = new HashSet<>();
    private long sequence;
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

    public Route get(Train train) {
        return routes.get(train);
    }

    public boolean containsKey(Train train) {
        return routes.containsKey(train);
    }

    List<Train> trains() {
        return List.copyOf(routes.keySet());
    }

    public void put(Train train, Route route) {
        var old = routes.put(train, route);
        route.order = old == null ? sequence++ : old.order;
        if (old != null) unindex(train, old);
        if (route.path.isEmpty()) return;
        var bounds = Bounds.of(route.minX, route.maxX, route.minZ, route.maxZ);
        if (bounds.oversized()) oversized.add(train);
        else bounds.visit(key -> cells.computeIfAbsent(key, ignored -> new HashSet<>()).add(train));
    }

    private void unindex(Train train, Route route) {
        if (route.path.isEmpty() || oversized.remove(train)) return;
        Bounds.of(route.minX, route.maxX, route.minZ, route.maxZ).visit(key -> {
            var bucket = cells.get(key);
            bucket.remove(train);
            if (bucket.isEmpty()) cells.remove(key);
        });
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
        return nearby(route.dimension, Bounds.of(route.minX - 2.5, route.maxX + 2.5,
            route.minZ - 2.5, route.maxZ + 2.5), yielding);
    }

    Iterable<Train> nearby(ResourceKey<Level> dimension, List<Vec3> path) {
        double minX = Double.POSITIVE_INFINITY, minZ = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;
        for (var point : path) {
            minX = Math.min(minX, point.x);
            maxX = Math.max(maxX, point.x);
            minZ = Math.min(minZ, point.z);
            maxZ = Math.max(maxZ, point.z);
        }
        return nearby(dimension, Bounds.of(minX - 2.5, maxX + 2.5, minZ - 2.5, maxZ + 2.5), Set.of());
    }

    private Iterable<Train> nearby(ResourceKey<Level> dimension, Bounds bounds, Set<Train> yielding) {
        queries++;
        possible += routes.size();
        if (routes.size() <= 16 || bounds.oversized()) {
            candidates += routes.size();
            return routes.keySet();
        }
        var matches = new HashSet<>(oversized);
        bounds.visit(key -> {
            var bucket = cells.get(key);
            if (bucket != null) matches.addAll(bucket);
        });
        // 已让行的远车仍需按登记顺序参与裁决，以便在原来的位置撤销让行。
        matches.addAll(yielding);
        var ordered = new ArrayList<Train>(matches.size());
        for (var train : matches) {
            var route = routes.get(train);
            if (route != null && route.dimension == dimension) ordered.add(train);
        }
        ordered.sort(Comparator.comparingLong(train -> routes.get(train).order));
        candidates += ordered.size();
        return ordered;
    }

    public record Statistics(long queries, long candidates, long possible) {}

    public Statistics statistics() {
        return new Statistics(queries, candidates, possible);
    }
}
