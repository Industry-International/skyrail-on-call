package com.xkmxz.skyrail_on_call.server.train.lifecycle;

import com.simibubi.create.content.trains.graph.TrackEdge;
import com.simibubi.create.content.trains.graph.TrackNode;
import com.simibubi.create.content.trains.graph.TrackNodeLocation;
import com.xkmxz.skyrail_on_call.server.train.cache.RouteStorage;
import com.xkmxz.skyrail_on_call.server.train.cache.TrackSnapshot;
import com.xkmxz.skyrail_on_call.server.train.cache.TrackChanges.Dependencies;
import com.xkmxz.skyrail_on_call.server.train.cache.TrackSnapshot.Node;
import com.xkmxz.skyrail_on_call.server.train.journey.ApproachRoute;
import com.xkmxz.skyrail_on_call.server.train.lifecycle.CallDispatch.Candidate;
import com.xkmxz.skyrail_on_call.server.train.lifecycle.CallDispatch.Exit;
import com.xkmxz.skyrail_on_call.server.train.lifecycle.CallDispatch.SideKey;
import com.xkmxz.skyrail_on_call.server.train.lifecycle.CallDispatch.Snapshot;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import net.minecraft.world.level.ChunkPos;

/** 一侧的静态探测结果。探测过程中增量采集，恢复时按派车配额逐项绑定。 */
final class ApproachStorage {
    private record Segment(TrackSnapshot edge, List<TrackSnapshot> from, List<TrackSnapshot> to) {}
    private record Turn(Node junction, Node exit) {}
    private record Point(int edge, double position, boolean inverted, int distance, int branch, int chunks, int route) {}
    private record Data(List<Segment> edges, List<List<Turn>> routes, List<long[]> chunks, List<Point> points) {}

    private final SideKey key;
    private final RouteStorage storage;
    private final RouteStorage.FileKey file;
    private final Data data = new Data(new ArrayList<>(), new ArrayList<>(), new ArrayList<>(), new ArrayList<>());
    private final Map<TrackEdge, Integer> edges = new IdentityHashMap<>();
    private final Map<ApproachRoute, Integer> routes = new IdentityHashMap<>();
    private final Map<Set<ChunkPos>, Integer> chunks = new IdentityHashMap<>();
    private boolean valid = true;

    ApproachStorage(SideKey key, RouteStorage storage) {
        this(key, storage, null);
    }

    ApproachStorage(SideKey key, RouteStorage storage, TrackEdge incoming) {
        this.key = key;
        this.storage = storage;
        var a = key.anchor();
        String identity = "approach/v2/" + TrackSnapshot.of(a.edge()) + "/" + a.position() + "/" + a.upsideDown()
            + "/" + a.axis() + "/" + a.platform() + "/" + a.positive() + "/" + a.negative() + "/" + key.side()
            + "/" + a.distance() + "/" + a.steps() + "/" + a.branches() + "/" + a.chunks() + "/" + key.bounds();
        if (incoming != null) identity += "/head/" + TrackSnapshot.of(incoming);
        file = storage.key(key.dimension().location().toString(), identity);
    }

    private static Segment segment(SideKey key, TrackEdge edge) {
        var from = neighbors(key, edge.node1);
        var to = neighbors(key, edge.node2);
        return from == null || to == null ? null : new Segment(TrackSnapshot.of(edge), from, to);
    }

    private static List<TrackSnapshot> neighbors(SideKey key, TrackNode node) {
        var graph = key.anchor().graph();
        var incoming = new ArrayList<TrackSnapshot>();
        for (var other : graph.getConnectionsFrom(node).keySet()) {
            var previous = graph.getConnectionsFrom(other).get(node);
            if (previous == null || previous.isInterDimensional()) return null;
            incoming.add(TrackSnapshot.of(previous));
        }
        incoming.sort(java.util.Comparator.comparingInt((TrackSnapshot s) -> s.from().x())
            .thenComparingInt(s -> s.from().y()).thenComparingInt(s -> s.from().z())
            .thenComparingInt(s -> s.from().offset()));
        return List.copyOf(incoming);
    }

    void observe(TrackEdge edge) {
        if (!valid || edges.containsKey(edge)) return;
        if (edge.isInterDimensional() || !key.dimension().equals(edge.node1.getLocation().getDimension())) {
            valid = false;
            return;
        }
        var captured = segment(key, edge);
        if (captured == null) {
            valid = false;
            return;
        }
        edges.put(edge, data.edges.size());
        data.edges.add(captured);
    }

    void record(TrackEdge edge, double position, boolean inverted, int distance, int branch,
                Set<ChunkPos> required, ApproachRoute route) {
        if (!valid) return;
        int routeId = routes.computeIfAbsent(route, value -> {
            data.routes.add(value.exits().entrySet().stream()
                .map(entry -> new Turn(Node.of(entry.getKey()), Node.of(entry.getValue()))).toList());
            return data.routes.size() - 1;
        });
        int chunkId = chunks.computeIfAbsent(required, value -> {
            data.chunks.add(value.stream().mapToLong(ChunkPos::toLong).toArray());
            return data.chunks.size() - 1;
        });
        data.points.add(new Point(edges.get(edge), position, inverted, distance, branch, chunkId, routeId));
    }

    void save() {
        save(false);
    }

    void save(boolean warmup) {
        if (valid && !data.points.isEmpty()) storage.write(file, data, warmup);
    }

    Restore read(long tick) {
        return new Restore(storage.read(file, Data.class, RouteStorage.Source.REROUTE), tick + 4);
    }

    Restore read(long tick, boolean warmup) {
        return new Restore(storage.read(file, Data.class, warmup ? RouteStorage.Source.WARMUP : RouteStorage.Source.CALL), warmup ? Long.MAX_VALUE : tick + 4);
    }

    final class Restore {
        private CompletableFuture<Data> future;
        private long deadline;
        private final List<TrackEdge> bound = new ArrayList<>();
        private final Dependencies dependencies = new Dependencies(key.anchor().graph());
        private final List<ApproachRoute> paths = new ArrayList<>();
        private final List<Set<ChunkPos>> required = new ArrayList<>();
        private final List<Candidate> candidates = new ArrayList<>();
        private final Map<TrackEdge, List<Exit>> exits = new HashMap<>();
        private int index;
        private Data saved;
        private Snapshot result;

        Restore(CompletableFuture<Data> future, long deadline) {
            this.future = future;
            this.deadline = deadline;
        }

        boolean waiting(long tick) {
            return !future.isDone() && tick < deadline;
        }

        void promote(long tick) {
            if (!future.isDone()) future = storage.read(file, Data.class, RouteStorage.Source.CALL);
            deadline = tick + 4;
        }

        Snapshot result() {
            return result;
        }

        // 返回 true 时仍需下一批恢复。结束时只有完整通过的快照才会发布。
        boolean advanceAndNeedsMore() {
            try {
                if (saved == null) {
                    saved = future.getNow(null);
                    if (saved == null || saved.points.isEmpty() || saved.points.size() > key.anchor().steps() * 2
                        || saved.edges.size() > key.anchor().steps() + 1 || saved.routes.size() > saved.points.size()
                        || saved.chunks.size() > saved.points.size()) return false;
                }
                if (bound.size() < saved.edges.size()) {
                    var entry = saved.edges.get(bound.size());
                    var edge = entry.edge.bind(key.anchor().graph(), key.dimension());
                    if (edge == null || !entry.equals(segment(key, edge))) return false;
                    bound.add(edge);
                    dependencies.include(edge);
                    return true;
                }
                if (paths.size() < saved.routes.size()) {
                    var graph = key.anchor().graph();
                    var exitsByNode = new HashMap<TrackNodeLocation, TrackNodeLocation>();
                    for (var turn : saved.routes.get(paths.size())) {
                        var from = graph.locateNode(turn.junction.location(key.dimension()));
                        var to = graph.locateNode(turn.exit.location(key.dimension()));
                        if (from == null || to == null || !graph.getConnectionsFrom(from).containsKey(to)) return false;
                        exitsByNode.put(from.getLocation(), to.getLocation());
                    }
                    paths.add(new ApproachRoute(Map.copyOf(exitsByNode)));
                    return true;
                }
                if (required.size() < saved.chunks.size()) {
                    var values = saved.chunks.get(required.size());
                    if (values.length > key.anchor().chunks()) return false;
                    var positions = new HashSet<ChunkPos>();
                    for (long packed : values) positions.add(new ChunkPos(packed));
                    required.add(Set.copyOf(positions));
                    return true;
                }
                for (int stop = Math.min(index + 8, saved.points.size()); index < stop; index++) {
                    var point = saved.points.get(index);
                    var edge = bound.get(point.edge);
                    var route = paths.get(point.route);
                    if (!Double.isFinite(point.position) || point.position < 0 || point.position > edge.getLength()) return false;
                    if (point.distance == 0) {
                        exits.computeIfAbsent(edge, ignored -> new ArrayList<>()).add(new Exit(point.position, route));
                    } else {
                        if (point.distance < CallDispatch.MIN_APPROACH || point.distance > key.anchor().distance() || point.branch < 0
                            || point.branch >= key.anchor().branches() || required.get(point.chunks).isEmpty()) return false;
                        candidates.add(new Candidate(edge, point.position, point.inverted, key.side(), point.distance,
                            required.get(point.chunks), route, point.branch));
                    }
                }
                if (index < saved.points.size()) return true;
                result = Snapshot.completed(candidates, exits, index, dependencies);
            } catch (RuntimeException invalid) {
                result = null;
            }
            return false;
        }
    }
}
