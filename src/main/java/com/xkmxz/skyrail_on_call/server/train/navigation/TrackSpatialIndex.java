package com.xkmxz.skyrail_on_call.server.train.navigation;

import com.simibubi.create.content.trains.graph.TrackEdge;
import com.simibubi.create.content.trains.graph.TrackGraph;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** 每张轨道图独立持有，按原图遍历顺序返回有向边，保持等距目标的优先级。 */
public final class TrackSpatialIndex {
    public interface Owner {
        TrackSpatialIndex skyrail$trackIndex();
    }

    private static final int MAX_CELLS = 64;
    private final Map<ResourceKey<Level>, Grid> dimensions = new HashMap<>();
    private final int checksum;

    public TrackSpatialIndex(TrackGraph graph) {
        checksum = graph.getChecksum();
        for (var location : graph.getNodes()) {
            var grid = dimensions.computeIfAbsent(location.getDimension(), key -> new Grid());
            for (var edge : graph.getConnectionsFrom(graph.locateNode(location)).values()) {
                if (!edge.isInterDimensional()) grid.add(edge);
            }
        }
    }

    public boolean outdated(TrackGraph graph) {
        return checksum != graph.getChecksum();
    }

    List<TrackEdge> nearby(ResourceKey<Level> dimension, Vec3 point, double radius) {
        var grid = dimensions.get(dimension);
        return grid == null ? List.of() : grid.nearby(point, radius);
    }

    private static int cell(double coordinate) {
        return (int) Math.floor(coordinate) >> 4;
    }

    private static final class Grid {
        private final List<TrackEdge> edges = new ArrayList<>();
        private final Long2ObjectOpenHashMap<List<Integer>> cells = new Long2ObjectOpenHashMap<>();
        private final BitSet fallback = new BitSet();

        void add(TrackEdge edge) {
            int id = edges.size();
            edges.add(edge);
            var from = edge.node1.getLocation();
            var to = edge.node2.getLocation();
            if (from.yOffsetPixels != 0 || to.yOffsetPixels != 0) {
                fallback.set(id);
                return;
            }
            var bounds = new AABB(from.getLocation(), to.getLocation());
            if (edge.isTurn()) {
                // 三次贝塞尔曲线位于两端点与两个控制点的凸包内。
                var curve = edge.getTurn();
                double handle = curve.getHandleLength();
                var a = curve.starts.getFirst();
                var b = curve.starts.getSecond();
                bounds = new AABB(a, b).minmax(new AABB(a.add(curve.axes.getFirst().scale(handle)),
                    b.add(curve.axes.getSecond().scale(handle)))).inflate(0.001);
            }
            int x0 = cell(bounds.minX), x1 = cell(bounds.maxX);
            int z0 = cell(bounds.minZ), z1 = cell(bounds.maxZ);
            if ((long) (x1 - x0 + 1) * (z1 - z0 + 1) > MAX_CELLS) {
                fallback.set(id);
                return;
            }
            for (int x = x0; x <= x1; x++) {
                for (int z = z0; z <= z1; z++) {
                    cells.computeIfAbsent(ChunkPos.asLong(x, z), key -> new ArrayList<>()).add(id);
                }
            }
        }

        List<TrackEdge> nearby(Vec3 point, double radius) {
            var selected = (BitSet) fallback.clone();
            for (int x = cell(point.x - radius); x <= cell(point.x + radius); x++) {
                for (int z = cell(point.z - radius); z <= cell(point.z + radius); z++) {
                    var bucket = cells.get(ChunkPos.asLong(x, z));
                    if (bucket != null) for (int id : bucket) selected.set(id);
                }
            }
            var result = new ArrayList<TrackEdge>(selected.cardinality());
            for (int id = selected.nextSetBit(0); id >= 0; id = selected.nextSetBit(id + 1)) {
                result.add(edges.get(id));
            }
            return result;
        }
    }
}
