package com.xkmxz.skyrail_on_call.server.train.navigation;

import com.simibubi.create.content.trains.entity.TravellingPoint;
import com.simibubi.create.content.trains.graph.DiscoveredPath;
import com.simibubi.create.content.trains.graph.TrackEdge;
import com.simibubi.create.content.trains.graph.TrackGraph;
import com.xkmxz.skyrail_on_call.config.Config.Performance;
import com.xkmxz.skyrail_on_call.server.train.cache.CacheManager;
import com.xkmxz.skyrail_on_call.server.train.cache.MemoryCache;
import com.xkmxz.skyrail_on_call.server.train.cache.RouteStorage;
import com.xkmxz.skyrail_on_call.server.train.cache.TrackSnapshot;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import net.minecraft.server.MinecraftServer;
import com.xkmxz.skyrail_on_call.server.train.cache.TrackChanges.Dependencies;
import java.util.ArrayList;
import java.util.List;

/** Create 已完成实时选路后才复用几何，路径成本和导航对象仍归当前列车。 */
public final class RouteGeometryCache {
    private record Key(TrackGraph graph, TrackEdge start, double from,
                       boolean backwards, TrackEdge end, double to, List<TrackEdge> branches) {}

    private record Geometry(long[] encoded, Dependencies dependencies) {}
    private final MemoryCache<Key, Geometry> geometry;
    private final RouteStorage storage;
    private record Saved(List<TrackSnapshot> edges, long[] encoded) {}
    private final Map<String, CompletableFuture<Map<String, Saved>>> recent = new HashMap<>();
    private int expires;
    private boolean preloadFinished;

    public RouteGeometryCache(CacheManager caches) {
        storage = caches.storage();
        geometry = caches.register("geometryKiB", Performance.GEOMETRY_CACHE::get, 12000,
            data -> Math.ceilDiv(data.encoded.length, 128));
        geometry.validateWith(data -> data.dependencies.valid());
    }

    public void preload(MinecraftServer server) {
        if (preloadFinished || Performance.GEOMETRY_CACHE.get() == 0) return;
        if (recent.isEmpty()) expires = server.getTickCount() + 1200;
        if (recent.values().stream().anyMatch(task -> !task.isDone())) return;
        for (var dimension : server.levelKeys()) {
            if (recent.size() >= 8) break;
            String name = dimension.location().toString();
            if (recent.containsKey(name)) continue;
            recent.put(name, storage.recentGeometry(name, Saved.class));
            return;
        }
        preloadFinished = true;
    }

    public void expirePreload(int tick) {
        if (!recent.isEmpty() && (tick >= expires || Performance.GEOMETRY_CACHE.get() == 0)) {
            clearPreload();
        }
    }

    public void clearPreload() {
        recent.values().forEach(task -> task.cancel(false));
        recent.clear();
        preloadFinished = true;
    }

    final class Trace {
        private final RouteStorage.FileKey file;
        private final String dimension;
        private List<TrackSnapshot> snapshot;
        private final Dependencies dependencies;

        Trace(Key key, String dimension) {
            dependencies = new Dependencies(key.graph);
            this.dimension = dimension;
            var base = storage.key(dimension, "geometry/" + TrackSnapshot.Node.of(key.start.node1.getLocation())
                + "/" + TrackSnapshot.Node.of(key.start.node2.getLocation()) + "/" + key.from + "/" + key.backwards
                + "/" + TrackSnapshot.Node.of(key.end.node1.getLocation())
                + "/" + TrackSnapshot.Node.of(key.end.node2.getLocation()) + "/" + key.to);
            file = base == null ? null : new RouteStorage.FileKey(base.directory().resolve("geometry"), base.identity());
        }

        long[] restore(List<TrackEdge> edges) {
            edges.forEach(dependencies::include);
            if (file == null || edges.size() > 512) return null;
            snapshot = edges.stream().map(TrackSnapshot::of).toList();
            var pending = recent.get(dimension);
            if (pending == null) return null;
            if (!pending.isDone() || pending.isCompletedExceptionally()) return null;
            var loaded = pending.getNow(null);
            if (loaded == null || loaded.isEmpty()) return null;
            var saved = loaded.remove(file.identity());
            if (saved == null || saved.encoded == null || saved.encoded.length != edges.size() * 12
                || !snapshot.equals(saved.edges)) return null;
            for (long value : saved.encoded) if (!Double.isFinite(Double.longBitsToDouble(value))) return null;
            return saved.encoded.clone();
        }

        void save(long[] encoded) {
            if (snapshot != null) storage.write(file, new Saved(snapshot, encoded.clone()));
        }
    }

    long[] resolve(RemoteTrackDestination destination, DiscoveredPath path, TravellingPoint front) {
        if (Performance.GEOMETRY_CACHE.get() == 0) return NavigationTrips.buildGeometry(destination, path, front);
        var graph = destination.graph;
        var branches = new ArrayList<TrackEdge>(path.path.size());
        for (var nodes : path.path) {
            var edge = graph.getConnection(nodes);
            if (edge == null) return NavigationTrips.buildGeometry(destination, path, front);
            branches.add(edge);
        }
        var key = new Key(graph,
            front.edge, front.position, path.distance < 0, destination.edge,
            destination.getLocationOn(destination.edge), List.copyOf(branches));
        var cached = geometry.get(key);
        if (cached != null) return cached.encoded.clone();
        var trace = new Trace(key, destination.dimension().location().toString());
        var encoded = NavigationTrips.buildGeometry(destination, path, front, trace);
        if (encoded.length > 0 && encoded.length <= Performance.GEOMETRY_CACHE.get() * 128) {
            geometry.put(key, new Geometry(encoded.clone(), trace.dependencies));
        }
        return encoded;
    }
}
