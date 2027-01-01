package com.xkmxz.skyrail_on_call.server.train.safety;

import static com.xkmxz.skyrail_on_call.server.train.runtime.TrainRuntime.components;

import com.simibubi.create.Create;
import com.simibubi.create.content.trains.entity.Train;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainIndex;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainRuntime;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

// 格子只筛选候选。列车移动后按车替换旧段，冲突裁决仍按 Create 的顺序。
public final class TrainBodyGrid {
    private final ResourceKey<Level> dimension;
    private final boolean protectedOnly;
    private final Map<Train, List<Body>> segments = new HashMap<>();
    private final Long2ObjectOpenHashMap<List<Body>> cells = new Long2ObjectOpenHashMap<>();
    private final Set<Train> uncertain = new HashSet<>();
    private final Set<Train> dirty = new HashSet<>();
    private final List<Body> oversized = new ArrayList<>();
    private long reachQueries;

    private final TrainIndex order;

    TrainBodyGrid(ResourceKey<Level> dimension, boolean protectedOnly, TrainIndex order) {
        this.order = order;
        this.dimension = dimension;
        this.protectedOnly = protectedOnly;
    }

    void protectionChanged(Train train) {
        dirty.add(train);
    }

    void invalidateExisting(Train train) {
        if (segments.containsKey(train) || uncertain.contains(train)) dirty.add(train);
    }

    void moved(Train train) {
        if (!protectedOnly || segments.containsKey(train) || uncertain.contains(train)
            || TrainProtection.isProtected(train)) dirty.add(train);
    }

    private static int cell(double coordinate) {
        return (int) Math.floor(coordinate) >> 4;
    }

    private void index(Body body, boolean adding) {
        if (body.lengthSq > 256 * 256) {
            if (adding) oversized.add(body);
            else oversized.remove(body);
            return;
        }
        var from = body.from;
        var to = body.to;
        int minX = cell(Math.min(from.x, to.x) - 2.5);
        int maxX = cell(Math.max(from.x, to.x) + 2.5);
        int minZ = cell(Math.min(from.z, to.z) - 2.5);
        int maxZ = cell(Math.max(from.z, to.z) + 2.5);
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                long key = BlockPos.asLong(x, 0, z);
                if (adding) {
                    cells.computeIfAbsent(key, ignored -> new ArrayList<>()).add(body);
                } else {
                    var entries = cells.get(key);
                    entries.remove(body);
                    if (entries.isEmpty()) cells.remove(key);
                }
            }
        }
    }

    private void add(Train train, Vec3 from, Vec3 to) {
        var body = new Body(train, from, to);
        segments.computeIfAbsent(train, ignored -> new ArrayList<>()).add(body);
        index(body, true);
    }

    private void capture(Train train) {
        if (train.invalid || train.graph == null) {
            uncertain.add(train);
            return;
        }
        Vec3 previous = null;
        for (var car : train.carriages) {
            var first = car.getLeadingPoint();
            var last = car.getTrailingPoint();
            if (first.edge == null || last.edge == null || first.node1 == null || last.node1 == null
                || first.edge.isInterDimensional() || last.edge.isInterDimensional()
                || first.node1.getLocation().getDimension() != dimension || last.node1.getLocation().getDimension() != dimension) {
                uncertain.add(train);
                previous = null;
                continue;
            }
            var from = first.getPosition(train.graph);
            var to = last.getPosition(train.graph);
            if (previous != null) add(train, previous, from);
            add(train, from, to);
            previous = to;
        }
    }

    void update(Train train) {
        uncertain.remove(train);
        var old = segments.remove(train);
        if (old != null) for (var body : old) index(body, false);
        if (Create.RAILWAYS.trains.get(train.id) != train) return;
        if (protectedOnly && !TrainProtection.isProtected(train)) return;
        capture(train);
    }

    void flush() {
        for (var train : dirty) update(train);
        dirty.clear();
    }

    private List<Body> candidates(Vec3 point) {
        return cells.getOrDefault(BlockPos.asLong(cell(point.x), 0, cell(point.z)), List.of());
    }

    private static final class Body {
        private final Train owner;
        private final Vec3 from;
        private final Vec3 to;
        private final Vec3 delta;
        private final double lengthSq;
        private long lastReachQuery;

        private Body(Train owner, Vec3 from, Vec3 to) {
            this.owner = owner;
            this.from = from;
            this.to = to;
            delta = to.subtract(from);
            lengthSq = from.distanceToSqr(to);
        }

        double distanceSquared(Vec3 point) {
            double t = lengthSq == 0 ? 0 : Math.clamp(point.subtract(from).dot(delta) / lengthSq, 0, 1);
            return point.distanceToSqr(from.add(delta.scale(t)));
        }

        public boolean near(Vec3 point) {
            return distanceSquared(point) <= 6.25;
        }
    }

    public static final class Obstacles {
        private final TrainBodyGrid grid;
        private final Train self;
        public final ResourceKey<Level> dimension;
        private final boolean checkCreate;

        Obstacles(TrainBodyGrid grid, Train self) {
            this.grid = grid;
            this.self = self;
            dimension = grid.dimension;
            checkCreate = needsNativeCheck();
        }

        private boolean include(Train train) {
            return train != self && (!grid.protectedOnly || TrainProtection.isProtected(train));
        }

        private boolean needsNativeCheck() {
            for (var body : grid.oversized) if (include(body.owner)) return true;
            for (var train : grid.uncertain) {
                if (include(train) && (train.invalid || train.graph == null || self != null && self.graph == train.graph))
                    return true;
            }
            return false;
        }

        public boolean hasOthers() {
            if (grid.protectedOnly) {
                for (var train : grid.segments.keySet()) if (include(train)) return true;
                return false;
            }
            return grid.segments.size() > (grid.segments.containsKey(self) ? 1 : 0);
        }

        public boolean mayCollide(Vec3 from, Vec3 to) {
            if (checkCreate || from.distanceToSqr(to) > 1) return true;
            for (var body : grid.candidates(from)) if (include(body.owner)) return true;
            return false;
        }

        public boolean withinReach(Vec3 origin, double distance) {
            int minX = TrainBodyGrid.cell(origin.x - distance);
            int maxX = TrainBodyGrid.cell(origin.x + distance);
            int minZ = TrainBodyGrid.cell(origin.z - distance);
            int maxZ = TrainBodyGrid.cell(origin.z + distance);
            // 长距离或稀疏场景直接遍历车体，避免大量空格查询。
            long area = (long) (maxX - minX + 1) * (maxZ - minZ + 1);
            double distanceSquared = distance * distance;
            if (grid.oversized.isEmpty() && area <= grid.cells.size()) {
                // 同一线段可能覆盖多个格子，每次搜索只检查一次。
                long query = ++grid.reachQueries;
                for (int x = minX; x <= maxX; x++) {
                    for (int z = minZ; z <= maxZ; z++) {
                        var bodies = grid.cells.get(BlockPos.asLong(x, 0, z));
                        if (bodies == null) continue;
                        for (var body : bodies) {
                            if (body.lastReachQuery == query) continue;
                            body.lastReachQuery = query;
                            if (include(body.owner) && body.distanceSquared(origin) <= distanceSquared) return true;
                        }
                    }
                }
                return false;
            }
            for (var entry : grid.segments.entrySet()) {
                if (!include(entry.getKey())) continue;
                for (var body : entry.getValue()) if (body.distanceSquared(origin) <= distanceSquared) return true;
            }
            return false;
        }

        public boolean onTrack(Vec3 point) {
            if (!grid.oversized.isEmpty()) return withinReach(point, 0.5);
            for (var body : grid.candidates(point)) {
                if (include(body.owner) && body.distanceSquared(point) <= 0.25) return true;
            }
            return false;
        }

        public boolean near(Train train, Vec3 point) {
            if (!include(train)) return false;
            for (var body : grid.segments.getOrDefault(train, List.of())) {
                if (body.near(point)) return true;
            }
            return false;
        }

        public Train blockingTrain(Vec3 point) {
            var blocker = firstBlocker(point);
            return blocker == null ? null : blocker.owner;
        }

        private Body firstBlocker(Vec3 point) {
            if (!grid.oversized.isEmpty()) {
                for (var train : Create.RAILWAYS.trains.values()) {
                    if (!include(train)) continue;
                    for (var body : grid.segments.getOrDefault(train, List.of())) if (body.near(point)) return body;
                }
                return null;
            }
            Body best = null;
            for (var body : grid.candidates(point)) {
                if (!include(body.owner) || !body.near(point)) continue;
                if (best == null || grid.order.rank(body.owner) < grid.order.rank(best.owner)) best = body;
            }
            return best;
        }
    }

    public static Obstacles bodies(Train self, ResourceKey<Level> dimension) {
        return bodies(self, dimension, false);
    }

    public static Obstacles bodies(Train self, ResourceKey<Level> dimension, boolean navigatingOnly) {
        var index = TrainRuntime.index();
        var state = components().spatial;
        state.bodyQueries++;
        var grids = navigatingOnly ? state.protectedBodies : state.bodies;
        var grid = grids.get(dimension);
        if (grid == null) {
            grid = new TrainBodyGrid(dimension, navigatingOnly, index);
            var candidates = navigatingOnly ? index.protectedCandidates() : Create.RAILWAYS.trains.values();
            for (var train : candidates) grid.capture(train);
            grids.put(dimension, grid);
            state.bodyBuilds++;
        } else if (!grid.dirty.isEmpty()) {
            state.bodyUpdates += grid.dirty.size();
            grid.flush();
        }
        return new Obstacles(grid, self);
    }

}
