package com.xkmxz.skyrail_on_call.server.train.navigation;

import com.simibubi.create.content.trains.entity.TravellingPoint;
import com.simibubi.create.content.trains.graph.DiscoveredPath;
import com.simibubi.create.content.trains.graph.TrackEdge;
import com.simibubi.create.content.trains.graph.TrackGraph;
import com.xkmxz.skyrail_on_call.config.Config.Performance;
import com.xkmxz.skyrail_on_call.server.train.cache.CacheManager;
import com.xkmxz.skyrail_on_call.server.train.cache.MemoryCache;
import com.xkmxz.skyrail_on_call.server.train.signal.SignalControl.TrackRevision;
import java.util.ArrayList;
import java.util.List;

/** Create 已完成实时选路后才复用几何，路径成本和导航对象仍归当前列车。 */
public final class RouteGeometryCache {
    private record Key(TrackGraph graph, long revision, int checksum, TrackEdge start, double from,
                       boolean backwards, TrackEdge end, double to, List<TrackEdge> branches) {}

    private final MemoryCache<Key, long[]> geometry;

    public RouteGeometryCache(CacheManager caches) {
        geometry = caches.register("geometryKiB", Performance.GEOMETRY_CACHE::get, 12000,
            data -> Math.ceilDiv(data.length, 128));
    }

    long[] resolve(RemoteTrackDestination destination, DiscoveredPath path, TravellingPoint front) {
        var graph = destination.graph;
        var branches = new ArrayList<TrackEdge>(path.path.size());
        for (var nodes : path.path) {
            var edge = graph.getConnection(nodes);
            if (edge == null) return NavigationTrips.buildGeometry(destination, path, front);
            branches.add(edge);
        }
        var key = new Key(graph, ((TrackRevision) graph).skyrail$revision(), graph.getChecksum(),
            front.edge, front.position, path.distance < 0, destination.edge,
            destination.getLocationOn(destination.edge), List.copyOf(branches));
        var cached = geometry.get(key);
        if (cached != null) return cached.clone();
        var encoded = NavigationTrips.buildGeometry(destination, path, front);
        if (encoded.length > 0 && encoded.length <= Performance.GEOMETRY_CACHE.get() * 128) {
            geometry.put(key, encoded.clone());
        }
        return encoded;
    }
}
