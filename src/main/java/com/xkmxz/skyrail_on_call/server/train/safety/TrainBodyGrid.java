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
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

// 格子只筛选候选。列车移动后按车替换旧段，冲突裁决仍按 Create 的顺序。
public final class TrainBodyGrid {
    private final ResourceKey<Level> dimension;
    private final Map<Train, List<Body>> segments = new HashMap<>();
    private final Long2ObjectOpenHashMap<List<Body>> cells = new Long2ObjectOpenHashMap<>();
    private final Set<Train> uncertain = new HashSet<>();
    private final Set<Train> dirty = new HashSet<>();
    private final List<Body> oversized = new ArrayList<>();
    private long reachQueries;
    private long revision;

    private final TrainIndex index;

    private TrainBodyGrid(ResourceKey<Level> dimension, TrainIndex index) {
        this.index = index;
        this.dimension = dimension;
    }

    void invalidateExisting(Train train) {
        if (segments.containsKey(train) || uncertain.contains(train)) dirty.add(train);
    }

    void moved(Train train) {
        dirty.add(train);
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

    private static boolean segmentChanged(List<Body> existing, int index, Vec3 from, Vec3 to) {
        if (existing == null || index >= existing.size()) return true;
        var body = existing.get(index);
        return !body.from.equals(from) || !body.to.equals(to);
    }

    // 复核和建表走同一条路径，包括车厢间的连接段和跨维度断点。
    private boolean capture(Train train, boolean compare) {
        var existing = segments.get(train);
        int next = 0;
        boolean incomplete = false;
        if (train.invalid || train.graph == null) {
            if (!compare) uncertain.add(train);
            return existing == null && uncertain.contains(train);
        }
        Vec3 previous = null;
        for (var car : train.carriages) {
            var first = car.getLeadingPoint();
            var last = car.getTrailingPoint();
            if (first.edge == null || last.edge == null || first.node1 == null || last.node1 == null
                || first.edge.isInterDimensional() || last.edge.isInterDimensional()
                || first.node1.getLocation().getDimension() != dimension || last.node1.getLocation().getDimension() != dimension) {
                incomplete = true;
                previous = null;
                continue;
            }
            var from = first.getPosition(train.graph);
            var to = last.getPosition(train.graph);
            if (compare) {
                if (previous != null && segmentChanged(existing, next++, previous, from)) return false;
                if (segmentChanged(existing, next++, from, to)) return false;
            } else {
                if (previous != null) add(train, previous, from);
                add(train, from, to);
            }
            previous = to;
        }
        if (!compare && incomplete) uncertain.add(train);
        if (!compare) return true;
        return incomplete == uncertain.contains(train) && next == (existing == null ? 0 : existing.size());
    }

    private void update(Train train) {
        uncertain.remove(train);
        var old = segments.remove(train);
        if (old != null) for (var body : old) index(body, false);
        if (Create.RAILWAYS.trains.get(train.id) != train) return;
        capture(train, false);
    }

    void verify(Train train) {
        if (!dirty.contains(train) && !capture(train, true)) dirty.add(train);
    }

    private void flush() {
        revision++;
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
            double projection = (point.x - from.x) * delta.x + (point.y - from.y) * delta.y
                + (point.z - from.z) * delta.z;
            double t = lengthSq == 0 ? 0 : Math.clamp(projection / lengthSq, 0, 1);
            return point.distanceToSqr(from.x + delta.x * t, from.y + delta.y * t, from.z + delta.z * t);
        }

        boolean overlaps(int x, int y, int z) {
            return Math.max(from.x, to.x) >= x - 2.5 && Math.min(from.x, to.x) <= x + 6.5
                && Math.max(from.y, to.y) >= y - 2.5 && Math.min(from.y, to.y) <= y + 6.5
                && Math.max(from.z, to.z) >= z - 2.5 && Math.min(from.z, to.z) <= z + 6.5;
        }

        boolean near(Vec3 point) {
            return distanceSquared(point) <= 6.25;
        }
    }

    public static final class Obstacles {
        private final TrainBodyGrid grid;
        private final Train self;
        public final ResourceKey<Level> dimension;
        private final boolean checkCreate;
        private final boolean protectedOnly;
        private List<Body> local;
        private int localX, localY, localZ;
        private long localRevision;

        // 连续探测只复用同一小格的几何候选。保护资格和精确距离仍逐点判断。
        private List<Body> nearby(Vec3 point) {
            int x = (int) Math.floor(point.x) & ~3;
            int y = (int) Math.floor(point.y) & ~3;
            int z = (int) Math.floor(point.z) & ~3;
            if (local != null && localRevision == grid.revision && x == localX && y == localY && z == localZ)
                return local;
            var bodies = grid.candidates(point);
            if (bodies.size() < 12 && grid.oversized.isEmpty()) return bodies;
            if (local == null) local = new ArrayList<>();
            else local.clear();
            localRevision = grid.revision;
            localX = x;
            localY = y;
            localZ = z;
            for (var body : bodies) {
                if (body.owner != self && body.overlaps(x, y, z)) local.add(body);
            }
            for (var body : grid.oversized) {
                if (body.owner != self && body.overlaps(x, y, z)) local.add(body);
            }
            return local;
        }

        private Obstacles(TrainBodyGrid grid, Train self, boolean protectedOnly) {
            this.protectedOnly = protectedOnly;
            this.grid = grid;
            this.self = self;
            dimension = grid.dimension;
            checkCreate = needsNativeCheck();
        }

        // 两种查询共用几何数据，保护资格按查询时的驾驶和导航状态判断。
        private boolean include(Train train) {
            return train != self && (!protectedOnly || grid.index.protectedCandidate(train));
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
            if (protectedOnly) {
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
            if (area <= grid.cells.size()) {
                for (var body : grid.oversized) {
                    if (body.owner != self && body.distanceSquared(origin) <= distanceSquared && include(body.owner))
                        return true;
                }
                // 同一线段可能覆盖多个格子，每次搜索只检查一次。
                long query = ++grid.reachQueries;
                for (int x = minX; x <= maxX; x++) {
                    for (int z = minZ; z <= maxZ; z++) {
                        var bodies = grid.cells.get(BlockPos.asLong(x, 0, z));
                        if (bodies == null) continue;
                        for (var body : bodies) {
                            if (body.owner == self || body.lastReachQuery == query) continue;
                            body.lastReachQuery = query;
                            if (body.distanceSquared(origin) <= distanceSquared && include(body.owner)) return true;
                        }
                    }
                }
                return false;
            }
            for (var entry : grid.segments.entrySet()) {
                if (entry.getKey() == self) continue;
                for (var body : entry.getValue()) {
                    if (body.distanceSquared(origin) > distanceSquared) continue;
                    if (include(body.owner)) return true;
                    break;
                }
            }
            return false;
        }

        public boolean onTrack(Vec3 point) {
            for (var body : nearby(point)) {
                if (body.owner != self && body.distanceSquared(point) <= 0.25 && include(body.owner)) return true;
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
            return matchingTrain(point, train -> true);
        }

        public Train matchingTrain(Vec3 point, Predicate<Train> matches) {
            Train best = null;
            for (var body : nearby(point)) {
                var train = body.owner;
                if (!include(train) || !body.near(point)) continue;
                if (best != null && grid.index.rank(train) >= grid.index.rank(best)) continue;
                if (matches.test(train)) best = train;
            }
            return best;
        }

    }

    public static Obstacles bodies(Train self, ResourceKey<Level> dimension) {
        return bodies(self, dimension, false);
    }

    public static Obstacles bodies(Train self, ResourceKey<Level> dimension, boolean protectedOnly) {
        var index = TrainRuntime.index();
        var state = components().spatial;
        state.bodyQueries++;
        state.verifyPositions(index);
        var grids = state.bodies;
        var grid = grids.get(dimension);
        if (grid == null) {
            grid = new TrainBodyGrid(dimension, index);
            for (var train : index.bodyCandidates()) {
                state.track(train);
                grid.capture(train, false);
            }
            grids.put(dimension, grid);
            state.bodyBuilds++;

        }
        if (!grid.dirty.isEmpty()) {
            state.bodyUpdates += grid.dirty.size();
            grid.flush();
        }
        return new Obstacles(grid, self, protectedOnly);
    }

}
