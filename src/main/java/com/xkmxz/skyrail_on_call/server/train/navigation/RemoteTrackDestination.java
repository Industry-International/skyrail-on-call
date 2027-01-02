package com.xkmxz.skyrail_on_call.server.train.navigation;

import com.xkmxz.skyrail_on_call.server.train.runtime.TrainRuntime;

import com.simibubi.create.content.trains.entity.Train;
import com.simibubi.create.content.trains.entity.TravellingPoint;
import com.simibubi.create.content.trains.graph.DiscoveredPath;
import com.simibubi.create.content.trains.graph.EdgePointType;
import com.simibubi.create.content.trains.graph.TrackEdge;
import com.simibubi.create.content.trains.graph.TrackGraph;
import com.simibubi.create.content.trains.graph.TrackNode;
import com.simibubi.create.content.trains.station.GlobalStation;
import com.xkmxz.skyrail_on_call.server.callsign.BoundCallStops;
import com.xkmxz.skyrail_on_call.server.callsign.CallStopNames;
import com.xkmxz.skyrail_on_call.server.callsign.StationBindings;
import com.xkmxz.skyrail_on_call.server.train.driving.DriverCruise;
import com.xkmxz.skyrail_on_call.server.train.journey.CallJourney;
import com.xkmxz.skyrail_on_call.server.train.journey.StationStops;
import com.xkmxz.skyrail_on_call.server.train.lifecycle.TrainPlacement;
import com.xkmxz.skyrail_on_call.server.train.motion.ConstraintSource;
import com.xkmxz.skyrail_on_call.server.train.motion.MotionResolver;
import com.xkmxz.skyrail_on_call.server.train.signal.SignalControl;
import java.util.ArrayList;
import java.util.UUID;
import java.util.function.Supplier;
import javax.annotation.Nullable;
import net.createmod.catnip.data.Couple;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.apache.commons.lang3.mutable.MutableObject;

public final class RemoteTrackDestination extends GlobalStation {
    private static final ThreadLocal<Train> STARTING_AUTOMATIC = new ThreadLocal<>();
    private static final ThreadLocal<java.util.function.Predicate<TrackEdge>> DETOUR = new ThreadLocal<>();
    private boolean automatic;
    private boolean remoteCall;
    private boolean reached;
    private BlockPos cabStop;
    private Component cabName;
    final TrackGraph graph;
    final TrackEdge edge;
    final TrackEdge reverse;
    final Vec3 location;
    private final StationBindings bindings;
    private final StationBindings.Link link;

    public RemoteTrackDestination(TrackGraph graph, TrackEdge edge, TrackEdge reverse, double fraction) {
        this(graph, edge, reverse, fraction, null, null);
    }

    RemoteTrackDestination(TrackGraph graph, TrackEdge edge, TrackEdge reverse, double fraction,
                           StationBindings bindings, StationBindings.Link link) {
        this.bindings = bindings;
        this.link = link;
        this.graph = graph;
        this.edge = edge;
        this.reverse = reverse;
        location = edge.getPosition(graph, fraction);
        setId(UUID.randomUUID());
        setType(EdgePointType.STATION);
        setLocation(Couple.create(edge.node1.getLocation(), edge.node2.getLocation()), edge.getLength() * fraction);
    }

    public ResourceKey<Level> dimension() {
        return edge.node1.getLocation().getDimension();
    }

    // 仅在驾驶台找站时把叫车点加入轨道。方向、制动距离和原版站台的先后顺序由 Create 判断。
    public static GlobalStation findCabStation(MinecraftServer server, Train train, boolean forward,
                                               Supplier<GlobalStation> search) {
        if (train.graph == null || train.carriages.isEmpty()) return search.get();
        var front = CallJourney.front(train, forward ? 1 : -1);
        if (front.edge == null || front.edge.isInterDimensional()) return search.get();
        var level = server.getLevel(front.node1.getLocation().getDimension());
        if (level == null) return search.get();
        var origin = front.getPosition(train.graph);
        double braking = train.speed * train.speed / (2 * train.acceleration());
        double radius = Math.max(32, 1.5 * braking) + 2;
        var candidates = new ArrayList<RemoteTrackDestination>();
        BoundCallStops.forEachTrack(level, track -> {
            if (track.distToCenterSqr(origin) > radius * radius) return;
            var anchor = TrainPlacement.trackAnchor(level, track);
            if (anchor == null || anchor.graph() != train.graph) return;
            var point = anchor.point();
            var reverse = train.graph.getConnection(Couple.create(point.node2, point.node1));
            if (reverse == null) return;
            double fraction = Math.clamp(point.position / point.edge.getLength(), 0.00001, 0.99999);
            var positive = new RemoteTrackDestination(train.graph, point.edge, reverse, fraction);
            var negative = new RemoteTrackDestination(train.graph, reverse, point.edge, 1 - fraction);
            positive.cabStop = track;
            negative.cabStop = track;
            candidates.add(positive);
            candidates.add(negative);
        });
        GlobalStation station;
        try {
            for (var stop : candidates) stop.edge.getEdgeData().addPoint(stop.graph, stop);
            station = search.get();
        } finally {
            for (var stop : candidates) stop.edge.getEdgeData().removePoint(stop.graph, stop);
        }
        if (station instanceof RemoteTrackDestination stop && stop.cabStop != null) {
            stop.cabName = CallStopNames.callSignName(level, stop.cabStop);
        }
        return station;
    }

    @Nullable
    public static Component cabName(ServerLevel level, GlobalStation station) {
        if (station instanceof RemoteTrackDestination stop) return stop.cabName;
        return CallStopNames.platformName(level, station);
    }

    public boolean isOn(TrackGraph currentGraph) {
        return isOn(currentGraph, link == null ? null : link.station(graph));
    }

    private boolean isOn(TrackGraph currentGraph, GlobalStation platform) {
        if (link != null) {
            if (bindings.at(link.sign()) != link || platform == null || platform.edgeLocation == null
                || !platform.edgeLocation.getFirst().equals(edge.node1.getLocation())
                || !platform.canApproachFrom(edge.node2)
                || Math.abs(platform.getLocationOn(edge) - getLocationOn(edge)) > 0.001) return false;
        }
        return currentGraph == graph
            && graph.getConnection(Couple.create(edge.node1, edge.node2)) == edge
            && graph.getConnection(Couple.create(edge.node2, edge.node1)) == reverse;
    }

    @Override
    public boolean canApproachFrom(TrackNode side) {
        return side == edge.node2;
    }

    public <T> T withEdgePoint(Supplier<T> action) {
        edge.getEdgeData().addPoint(graph, this);
        reverse.getEdgeData().addPoint(graph, this);
        try {
            return action.get();
        } finally {
            reverse.getEdgeData().removePoint(graph, this);
            edge.getEdgeData().removePoint(graph, this);
        }
    }

    public static boolean permits(TrackEdge edge) {
        var filter = DETOUR.get();
        return filter == null || filter.test(edge);
    }

    DiscoveredPath detour(Train train, boolean forward, Vec3 blocked, java.util.Set<UUID> blockedGroups) {
        DETOUR.set(candidate -> {
            if (candidate.isInterDimensional()) return false;
            if (!blockedGroups.isEmpty()) {
                int steps = Math.max(1, (int) Math.ceil(candidate.getLength()));
                for (int i = 0; i <= steps; i++) {
                    var id = candidate.getEdgeData().getGroupAtPosition(graph,
                        (double) i / steps);
                    if (blockedGroups.contains(id)) return false;
                }
            }
            int steps = Math.max(1, (int) Math.ceil(candidate.getLength()));
            if (blocked != null) {
                for (int i = 0; i <= steps; i++) {
                    if (candidate.getPosition(graph, (double) i / steps).distanceToSqr(blocked) <= 6.25) return false;
                }
            }
            return true;
        });
        try {
            return findPath(train, forward);
        } finally {
            DETOUR.remove();
        }
    }

    DiscoveredPath findPath(Train train, boolean forward) {
        if (link == null) return withEdgePoint(() -> search(train, forward, this));
        if (!isOn(train.graph) || !forward && !train.doubleEnded) return null;
        var target = link.station(graph);
        return target == null ? null : search(train, forward, target);
    }

    private DiscoveredPath search(Train train, boolean forward, GlobalStation target) {
        var start = CallJourney.front(train, forward ? 1 : -1);
        var initialEdge = forward ? start.edge : graph.getConnection(Couple.create(start.node2, start.node1));
        if (initialEdge == null) return null;
        var result = new MutableObject<DiscoveredPath>();
        var stations = new ArrayList<GlobalStation>();
        stations.add(target);
        TrainRuntime.timings().previews.search();
        train.navigation.search(Double.MAX_VALUE, Double.MAX_VALUE, forward, stations,
            (distance, cost, reachedVia, entry, station) -> {
                if (station != target || link != null && entry.getSecond() != edge) return false;
                // Create probes a new edge before recording its predecessor. Accept the
                // target now and reconstruct the path when the edge leaves the queue.
                if (entry.getSecond() != initialEdge && !reachedVia.containsKey(entry.getSecond())) return true;
                var branches = new ArrayList<Couple<TrackNode>>();
                var nodes = entry.getFirst();
                var visited = new java.util.HashSet<TrackEdge>();
                for (var current = entry.getSecond(); current != initialEdge; ) {
                    if (current == null || current.isInterDimensional() || visited.size() >= 4096
                        || !visited.add(current)) return false;
                    var step = reachedVia.get(current);
                    if (step == null) return false;
                    if (step.getFirst()) branches.addFirst(nodes);
                    nodes = step.getSecond();
                    current = graph.getConnection(nodes);
                }
                double remaining = distance - (edge.getLength() - getLocationOn(edge));
                if (remaining <= 0) return false;
                result.setValue(new DiscoveredPath(forward ? remaining : -remaining, cost, branches, this));
                return true;
            });
        return result.getValue();
    }

    RemoteTrackDestination offsetAlongTrack(double distance) {
        var point = new TravellingPoint(edge.node1, edge.node2, edge, getLocationOn(edge), false);
        if (!CallJourney.followTrack(graph, point, distance)) return null;
        var opposite = graph.getConnection(Couple.create(point.node2, point.node1));
        if (opposite == null || point.edge.isInterDimensional()) return null;
        return new RemoteTrackDestination(graph, point.edge, opposite,
            Math.clamp(point.position / point.edge.getLength(), 0.00001, 0.99999));
    }

    boolean aligns(Train train, int end) {
        if (!isOn(train.graph) || train.carriages.isEmpty()) return false;
        if (link != null) return StationStops.platformAligned(train, link.station(graph), end);
        var point = CallJourney.front(train, end);
        double locationOnTrack;
        if (point.edge == edge) locationOnTrack = getLocationOn(edge);
        else if (point.edge == reverse) locationOnTrack = getLocationOn(reverse);
        else return false;
        // TravellingPoint.getPosition adds a normal offset. Compare both positions on the rail.
        double fraction = point.position / point.edge.getLength();
        return Math.abs(point.position - locationOnTrack) <= 0.25
            && point.edge.getPosition(graph, fraction).distanceToSqr(location) <= 0.25 * 0.25;
    }

    boolean validatePickup(Train train, int end) {
        if (link == null) return true;
        var platform = link.station(graph);
        if (isOn(train.graph, platform) && StationStops.ensureDocked(train, platform, end)) return true;
        StationStops.releasePlatform(train, link.id());
        return false;
    }

    boolean dock(Train train, int end) {
        return link == null || StationStops.arrive(train, link.station(graph), end);
    }

    public double startAutomatic(Train train, DiscoveredPath path) {
        automatic = true;
        STARTING_AUTOMATIC.set(train);
        try {
            return withEdgePoint(() -> train.navigation.startNavigation(path));
        } finally {
            STARTING_AUTOMATIC.remove();
        }
    }

    public static boolean hasAutomaticConductor(Train train) {
        return STARTING_AUTOMATIC.get() == train
            || train.navigation.destination instanceof RemoteTrackDestination remote && remote.automatic;
    }

    void trackRemoteCall() {
        remoteCall = true;
    }

    public void finishArrival(Train train) {
        reached = automatic || remoteCall || cabStop != null;
        train.currentStation = null;
        train.reservedSignalBlocks.clear();
        cancelReservation(train);
    }

    public void tick(Train train, Level level, Runnable tick) {
        if (!isOn(train.graph) || train.derailed || cabStop != null && level instanceof ServerLevel serverLevel
            && !hasCabStop(serverLevel.getServer())) {
            SignalControl.cancelNavigation(train);
            MotionResolver.park(train, ConstraintSource.NAVIGATION);
            tick.run();
            return;
        }
        withEdgePoint(() -> {
            tick.run();
            return null;
        });
        if (reached && level instanceof ServerLevel serverLevel) {
            reached = false;
            if (cabName != null) DriverCruise.arrivedAtCallStop(train, cabName);
            else NavigationTrips.arrived(serverLevel.getServer(), train, this);
        }
    }

    private boolean hasCabStop(MinecraftServer server) {
        var level = server.getLevel(dimension());
        return level != null && BoundCallStops.contains(level, cabStop);
    }
}
