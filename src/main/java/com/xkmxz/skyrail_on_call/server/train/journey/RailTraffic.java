package com.xkmxz.skyrail_on_call.server.train.journey;

import static com.xkmxz.skyrail_on_call.server.train.runtime.TrainRuntime.components;

import com.simibubi.create.Create;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainIdentity;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainRuntime;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainIndex;
import com.simibubi.create.content.trains.entity.Train;
import com.simibubi.create.content.trains.entity.TravellingPoint;
import com.xkmxz.skyrail_on_call.config.Config.Performance;
import com.xkmxz.skyrail_on_call.train.TrackGeometry;
import com.xkmxz.skyrail_on_call.server.train.lifecycle.TemporaryTrains;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.Comparator;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/** Server-thread traffic control. A route is valid only for the navigation that acquired it. */
public final class RailTraffic {
    private static final double STOP_GAP = 16;
    private static final double RESUME_GAP = 32;
    private static final double MIN_LOOKAHEAD = 128;

    static final class Dispatch {
        final long order = components().sequence++;
        final Set<Train> yieldsTo = new HashSet<>();
        final Set<Train> checkedDetours = new HashSet<>();
        final Set<Train> singleTrack = new HashSet<>();
        Train candidate;
        Train oncoming;
        Train deferredPeer;
        long nextDetour;
        Train blocker;
        Map<Train, Set<UUID>> signalBlocks = Map.of();
        Train physicalBlocker;
        long blockedSince;
        Vec3 obstruction;
        long since;
        long lastCheck;
        long retryAt;
        int attempts;
        boolean loaded;

        int priority() {
            long age = blocker == null ? 0 : components().trafficTick - since;
            return (loaded ? 1 : 0) + (int) Math.min(2, age / 600);
        }

        void update(Train other, Vec3 point) {
            lastCheck = components().trafficTick;
            if (blocker != other) {
                since = components().trafficTick;
            }
            blocker = other;
            obstruction = point;
        }

        void updateDependency(Train train) {
            var signals = SignalControl.blockers(train);
            if (physicalBlocker != blocker || !signals.equals(signalBlocks)) {
                blockedSince = components().trafficTick;
                retryAt = 0;
                attempts = 0;
                physicalBlocker = blocker;
                signalBlocks = signals;
            }
        }

        @SuppressWarnings("BooleanMethodIsAlwaysInverted")
        boolean ready(Train train) {
            return (physicalBlocker != null || !signalBlocks.isEmpty()) && components().trafficTick - blockedSince >= 100
                && components().trafficTick >= retryAt && Math.abs(train.speed) <= 0.01;
        }

        List<Train> dependencies() {
            var peers = new ArrayList<>(signalBlocks.keySet());
            if (physicalBlocker != null && !signalBlocks.containsKey(physicalBlocker)) peers.add(physicalBlocker);
        return peers;
        }
    }

    private static final Comparator<Train> PRIORITY = Comparator
        .comparingInt((Train train) -> components().dispatches.get(train).priority()).reversed()
        .thenComparingLong(train -> components().dispatches.get(train).order);

    private static Dispatch dispatch(Train train) {
        return components().dispatches.computeIfAbsent(train, key -> {
            var state = new Dispatch();
            state.loaded = TemporaryTrains.hasPassengers(train);
            return state;
        });
    }

    static void forget(Train train) {
        components().dispatches.remove(train);
        for (var state : components().dispatches.values()) {
            state.yieldsTo.remove(train);
            state.checkedDetours.remove(train);
            state.singleTrack.remove(train);
            if (state.oncoming == train) state.oncoming = null;
            if (state.deferredPeer == train) state.deferredPeer = null;
        }
    }

    private RailTraffic() {}

    private record Sample(Vec3 point, Vec3 direction, double distance) {}

    static final class Route {
        final ResourceKey<Level> dimension;
        final RemoteTrackDestination destination;
        private Long2ObjectOpenHashMap<List<Sample>> cells;
        private double minX = Double.POSITIVE_INFINITY, minZ = Double.POSITIVE_INFINITY;
        private double maxX = Double.NEGATIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;
        final List<Sample> path = new ArrayList<>();
        double length;

        Route(ResourceKey<Level> dimension, RemoteTrackDestination destination) {
            this.dimension = dimension;
            this.destination = destination;
        }

        void add(Vec3 from, Vec3 to) {
            var delta = to.subtract(from);
            double span = delta.length();
            if (span < 1e-6) return;
            var direction = delta.normalize();
            int steps = (int) Math.ceil(span / 2);
            for (int i = 0; i <= steps; i++) {
                double t = (double) i / steps;
                var point = from.lerp(to, t);
                var sample = new Sample(point, direction, length + span * t);
                path.add(sample);
                minX = Math.min(minX, point.x);
                maxX = Math.max(maxX, point.x);
                minZ = Math.min(minZ, point.z);
                maxZ = Math.max(maxZ, point.z);
            }
            length += span;
        }

        private static long cell(Vec3 point, int x, int z) {
            return BlockPos.asLong(((int) Math.floor(point.x) >> 3) + x, 0,
                ((int) Math.floor(point.z) >> 3) + z);
        }

        Sample conflict(Sample sample, double cleared) {
            if (sample.point.x < minX - 2.5 || sample.point.x > maxX + 2.5
                || sample.point.z < minZ - 2.5 || sample.point.z > maxZ + 2.5) return null;
            // 路线构建完毕后才发布。没有接近其他列车的巡航路线无需创建索引。
            if (cells == null) {
                cells = new Long2ObjectOpenHashMap<>();
                for (var other : path) {
                    cells.computeIfAbsent(cell(other.point, 0, 0), key -> new ArrayList<>()).add(other);
                }
            }
            for (int x = -1; x <= 1; x++) {
                for (int z = -1; z <= 1; z++) {
                    var nearby = cells.get(cell(sample.point, x, z));
                    if (nearby == null) continue;
                    for (var other : nearby) {
                        if (other.distance < cleared || sample.direction.dot(other.direction) > 0.98) continue;
                        if (sample.point.distanceToSqr(other.point) <= 6.25) return other;
                    }
                }
            }
            return null;
        }
    }

    static void register(Train train, NavigationTrips.Plan plan) {
        TrainRuntime.protectionChanged(train);
        components().routes.remove(train);
        forget(train);
        if (plan == null || plan.geometry().length == 0) return;
        dispatch(train);
        components().routes.put(train, decode(plan));
    }

    private static Route decode(NavigationTrips.Plan plan) {
        var route = new Route(plan.destination().edge.node1.getLocation().getDimension(), plan.destination());
        var points = new ArrayList<Vec3>();
        for (var curve : TrackGeometry.decode(plan.geometry())) {
            points.clear();
            curve.sample(0.15, points::add);
            for (int i = 1; i < points.size(); i++) route.add(points.get(i - 1), points.get(i));
        }
        return route;
    }

    private static boolean valid(Train train, Route route) {
        return TrainIdentity.isCurrent(train)
            && train.navigation.destination == route.destination;
    }

    public static void cleanup() {
        var traffic = components();
        TrainSafety.finishTick();
        traffic.routes.entrySet().removeIf(entry -> !valid(entry.getKey(), entry.getValue())
            || entry.getValue().destination == null && !traffic.cruising.contains(entry.getKey()));
        traffic.cruising.clear();
        for (var train : List.copyOf(traffic.dispatches.keySet())) {
            if (!traffic.routes.containsKey(train)) {
                forget(train);
                continue;
            }
            var state = traffic.dispatches.get(train);
            if (traffic.trafficTick - state.lastCheck > 1) state.update(null, null);
            state.updateDependency(train);
            if (traffic.trafficTick % 20 == 0) state.loaded = TemporaryTrains.hasPassengers(train);
        }
        traffic.trafficTick++;
        if (traffic.trafficTick % Performance.MEETINGS.get() == 0) planMeeting();
        if (traffic.trafficTick % Performance.CYCLES.get() == 0) resolveCycles();
    }

    // Avoid a point inside the shared run, leaving both common approaches accessible.
    private static void planMeeting() {
        var traffic = components();
        for (var train : List.copyOf(traffic.routes.keySet())) {
            var state = traffic.dispatches.get(train);
            var peer = state.oncoming;
            state.oncoming = null;
            var route = traffic.routes.get(train);
            var other = traffic.routes.get(peer);
            if (other == null || route.destination == null || other.destination == null
                || train.graph != peer.graph || NavigationTrips.passingPair(NavigationTrips.activeTrip(train), peer)
                || state.checkedDetours.contains(peer)) continue;
            boolean trainWaiting = SignalControl.deferPassing(train);
            boolean peerWaiting = SignalControl.deferPassing(peer);
            if (trainWaiting && peerWaiting) continue;
            boolean waiting = trainWaiting || peerWaiting;
            if (waiting) {
                var moving = trainWaiting ? traffic.dispatches.get(peer) : state;
                var stopped = trainWaiting ? train : peer;
                if (moving.deferredPeer == stopped && traffic.trafficTick < moving.nextDetour) continue;
                moving.deferredPeer = stopped;
                moving.nextDetour = traffic.trafficTick + 100;
            } else {
                state.checkedDetours.add(peer);
                traffic.dispatches.get(peer).checkedDetours.add(train);
            }
            var blocked = meetingPoint(route, progress(train, route), other, progress(peer, other));
            if (blocked == null) continue;
            boolean yield = PRIORITY.compare(train, peer) > 0;
            if (tryDetour(yield ? train : peer, blocked) || tryDetour(yield ? peer : train, blocked)) return;
            if (waiting) continue;
            // Both approaches belong to the same uninterrupted single-track section.
            state.singleTrack.add(peer);
            traffic.dispatches.get(peer).singleTrack.add(train);
        }
    }

    private static boolean tryDetour(Train train, Vec3 blocked) {
        return !SignalControl.deferPassing(train) && NavigationTrips.reroute(train, blocked, Set.of());
    }

    private static Vec3 meetingPoint(Route route, double start, Route other, double peerStart) {
        int first = -1;
        for (int i = 0; i <= route.path.size(); i++) {
            if (i < route.path.size()) {
                var sample = route.path.get(i);
                if (sample.distance < start) continue;
                var match = other.conflict(sample, peerStart);
                if (match != null && match.direction.dot(sample.direction) < -0.9) {
                    if (first < 0) first = i;
                    continue;
                }
            }
            if (first < 0) continue;
            double from = route.path.get(first).distance;
            double to = route.path.get(i - 1).distance;
            if (to - from >= 2 * RESUME_GAP) {
                while (route.path.get(first).distance < (from + to) / 2) first++;
                return route.path.get(first).point;
            }
            first = -1;
        }
        return null;
    }

    public static void reset() {
        var traffic = components();
        SignalControl.reset();
        TrainSafety.reset();
        traffic.routes.clear();
        traffic.dispatches.clear();
        traffic.cruising.clear();
        traffic.trafficTick = traffic.sequence = 0;
    }

    public static boolean waiting(Train train) {
        var state = components().dispatches.get(train);
        return (state != null && state.blocker != null) || TrainSafety.held(train);
    }

    private record Visit(Train train, java.util.Iterator<Train> peers) {}

    private static void resolveCycles() {
        var traffic = components();
        // 同时保留车身和信号依赖。仅当前搜索栈中的回边构成互锁。
        var seen = new HashSet<Train>();
        var path = new ArrayList<Visit>();
        var positions = new HashMap<Train, Integer>();
        for (var start : traffic.dispatches.keySet()) {
            var first = traffic.dispatches.get(start);
            if (!first.ready(start) || !seen.add(start)) continue;
            positions.put(start, 0);
            path.add(new Visit(start, first.dependencies().iterator()));
            while (!path.isEmpty()) {
                var visit = path.getLast();
                if (!visit.peers.hasNext()) {
                    positions.remove(path.removeLast().train);
                    continue;
                }
                var next = visit.peers.next();
                var state = traffic.dispatches.get(next);
                if (state == null || !state.ready(next)) continue;
                var begin = positions.get(next);
                if (begin != null) {
                    var cycle = path.subList(begin, path.size());
                    var peers = new HashMap<Train, Train>();
                    for (int i = 0; i + 1 < cycle.size(); i++) {
                        peers.put(cycle.get(i).train, cycle.get(i + 1).train);
                    }
                    peers.put(visit.train, next);
                    if (unlock(cycle, peers)) return;
                } else if (seen.add(next)) {
                    positions.put(next, path.size());
                    path.add(new Visit(next, state.dependencies().iterator()));
                }
            }
        }
    }

    private static boolean unlock(List<Visit> cycle, Map<Train, Train> peers) {
        for (var visit : cycle) {
            var member = visit.train;
            var state = components().dispatches.get(member);
            if (!state.ready(member)) return false;
        }
        var members = new ArrayList<>(peers.keySet());
        members.sort(PRIORITY.reversed());
        for (var member : members) {
            var state = components().dispatches.get(member);
            state.retryAt = components().trafficTick + 100L * (1L << Math.min(3, state.attempts++));
        }
        for (var member : members) {
            var state = components().dispatches.get(member);
            var sections = state.signalBlocks.getOrDefault(peers.get(member), Set.of());
            var point = sections.isEmpty() ? state.obstruction : null;
            if ((point != null || !sections.isEmpty())
                && NavigationTrips.reroute(member, point, sections)) return true;
        }
        if (members.size() == 2) {
            for (var member : members) {
                if (PassingMove.begin(member, peers.get(member))) return true;
            }
        }
        return false;
    }

    private static double progress(Train train, Route route) {
        if (route.destination == null) return 0;
        return Math.max(0, route.length - Math.abs(train.navigation.distanceToDestination));
    }

    static double span(Train train) {
        double[] span = {0};
        train.forEachTravellingPointBackwards((wheel, spacing) -> span[0] += spacing);
        return span[0];
    }

    private static double tail(Train train, Route route) {
        return route.destination == null ? 0 : progress(train, route) - span(train) - 6;
    }

    // Keep a grant once its holder is within braking range. A later passenger
    // or an aging request may win a distant crossing, never an occupied one.
    private static boolean yields(Train train, Train other, double ahead, double theirs) {
        var self = components().dispatches.get(train);
        var peer = components().dispatches.get(other);
        // A grant at the opposite switch must not prevent entry into a free siding.
        if (!self.singleTrack.contains(other)) {
            if (theirs > RESUME_GAP && ahead <= RESUME_GAP) return false;
            if (ahead > RESUME_GAP && theirs <= RESUME_GAP) return true;
        }
        if (self.yieldsTo.contains(other)) return true;
        if (peer.yieldsTo.contains(train)) return false;
        boolean committed = ahead < STOP_GAP;
        boolean peerCommitted = theirs < STOP_GAP;
        boolean yield = committed != peerCommitted ? peerCommitted : PRIORITY.compare(train, other) > 0;
        if (yield && theirs <= RESUME_GAP) self.yieldsTo.add(other);
        if (!yield && ahead <= RESUME_GAP) peer.yieldsTo.add(train);
        return yield;
    }

    private static Sample entrance(Route route, double start, Route other, double cleared, double horizon) {
        if (route.maxX + 2.5 < other.minX || other.maxX + 2.5 < route.minX
            || route.maxZ + 2.5 < other.minZ || other.maxZ + 2.5 < route.minZ) return null;
        int begin = 0;
        int end = route.path.size();
        while (begin < end) {
            int mid = (begin + end) >>> 1;
            if (route.path.get(mid).distance < start - 1) begin = mid + 1;
            else end = mid;
        }
        for (int i = begin; i < route.path.size(); i++) {
            var sample = route.path.get(i);
            if (sample.distance - start > horizon) break;
            if (other.conflict(sample, cleared) != null) return sample;
        }
        return null;
    }

    private static double conflictDistance(Train train, Route route, double horizon) {
        var state = components().dispatches.get(train);
        state.obstruction = null;
        state.candidate = null;
        double start = progress(train, route);
        var trip = NavigationTrips.activeTrip(train);
        for (var entry : components().routes.entrySet()) {
            var other = entry.getKey();
            var peer = entry.getValue();
            if (NavigationTrips.passingPair(trip, other)) continue;
            if (other == train || route.dimension != peer.dimension || !valid(other, peer)) continue;
            double peerTail = tail(other, peer);
            var sample = entrance(route, start, peer, peerTail, horizon);
            if (sample == null) {
                if (horizon >= MIN_LOOKAHEAD) state.yieldsTo.remove(other);
                continue;
            }
            // Compare arrival at this junction, not at the far end of a passing loop.
            double peerStart = progress(other, peer);
            var opposite = peer.conflict(sample, peerTail);
            if (opposite == null) continue;
            if (sample.direction.dot(opposite.direction) < -0.9 && !state.checkedDetours.contains(other)) {
                state.oncoming = other;
            }
            double theirs = opposite.distance - peerStart;
            if (state.singleTrack.contains(other)) {
                var entryPoint = entrance(peer, peerStart, route, tail(train, route), RESUME_GAP);
                theirs = entryPoint == null ? Double.POSITIVE_INFINITY : entryPoint.distance - peerStart;
            }
            double ahead = sample.distance - start;
            if (!yields(train, other, ahead, theirs)) continue;
            state.candidate = other;
            state.obstruction = sample.point;
            horizon = Math.max(0, ahead);
        }
        return horizon;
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

        boolean near(Vec3 point) {
            return distanceSquared(point) <= 6.25;
        }
    }

    // 格子只筛选候选。列车移动后按车替换旧段，冲突裁决仍按 Create 的顺序。
    static final class BodyGrid {
        private final ResourceKey<Level> dimension;
        private final boolean protectedOnly;
        private final Map<Train, List<Body>> segments = new HashMap<>();
        private final Long2ObjectOpenHashMap<List<Body>> cells = new Long2ObjectOpenHashMap<>();
        private final Set<Train> uncertain = new HashSet<>();
        private final Set<Train> dirty = new HashSet<>();
        private final List<Body> oversized = new ArrayList<>();
        private long reachQueries;

        private final TrainIndex order;

        BodyGrid(ResourceKey<Level> dimension, boolean protectedOnly, TrainIndex order) {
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
    }

    static final class Obstacles {
        private final BodyGrid grid;
        private final Train self;
        private final ResourceKey<Level> dimension;
        private final boolean checkCreate;

        Obstacles(BodyGrid grid, Train self) {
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

        boolean hasOthers() {
            if (grid.protectedOnly) {
                for (var train : grid.segments.keySet()) if (include(train)) return true;
                return false;
            }
            return grid.segments.size() > (grid.segments.containsKey(self) ? 1 : 0);
        }

        boolean mayCollide(Vec3 from, Vec3 to) {
            if (checkCreate || from.distanceToSqr(to) > 1) return true;
            for (var body : grid.candidates(from)) if (include(body.owner)) return true;
            return false;
        }

        boolean withinReach(Vec3 origin, double distance) {
            int minX = BodyGrid.cell(origin.x - distance);
            int maxX = BodyGrid.cell(origin.x + distance);
            int minZ = BodyGrid.cell(origin.z - distance);
            int maxZ = BodyGrid.cell(origin.z + distance);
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

        boolean onTrack(Vec3 point) {
            if (!grid.oversized.isEmpty()) return withinReach(point, 0.5);
            for (var body : grid.candidates(point)) {
                if (include(body.owner) && body.distanceSquared(point) <= 0.25) return true;
            }
            return false;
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

    static Obstacles bodies(Train self, ResourceKey<Level> dimension) {
        return bodies(self, dimension, false);
    }

    static Obstacles bodies(Train self, ResourceKey<Level> dimension, boolean navigatingOnly) {
        var index = TrainRuntime.index();
        var state = components();
        state.bodyQueries++;
        var grids = navigatingOnly ? state.protectedBodies : state.bodies;
        var grid = grids.get(dimension);
        if (grid == null) {
            grid = new BodyGrid(dimension, navigatingOnly, index);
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

    public static boolean canSpawn(ServerLevel level, List<Vec3> path) {
        return clearStop(level, path, null);
    }

    public static boolean clearStop(ServerLevel level, List<Vec3> path, Train selected) {
        if (path.isEmpty()) return true;
        var bodies = bodies(selected, level.dimension());
        for (var point : path) {
            if (bodies.firstBlocker(point) != null) return false;
        }
        for (var entry : components().routes.entrySet()) {
            var route = entry.getValue();
            var train = entry.getKey();
            if (level.dimension() != route.dimension || !valid(train, route)) continue;
            double cleared = tail(train, route);
            for (var point : path) {
                if (route.conflict(new Sample(point, Vec3.ZERO, 0), cleared) != null) return false;
            }
        }
        return true;
    }

    static boolean onRoute(Train train, Vec3 point) {
        var route = components().routes.get(train);
        return route != null && valid(train, route)
            && route.conflict(new Sample(point, Vec3.ZERO, 0), progress(train, route)) != null;
    }

    static boolean clearForRetreat(Train train, Train peer, NavigationTrips.Plan plan) {
        var route = decode(plan);
        var through = components().routes.get(peer);
        if (through == null || !valid(peer, through) || route.path.isEmpty()) return false;
        double parkedFrom = route.length - span(train) - 8;
        var obstacles = bodies(train, route.dimension);
        for (var sample : route.path) {
            if (obstacles.firstBlocker(sample.point) != null) return false;
        }
        for (var entry : components().routes.entrySet()) {
            var other = entry.getKey();
            var path = entry.getValue();
            if (other == train || path.dimension != route.dimension || !valid(other, path)) continue;
            double cleared = tail(other, path);
            for (var sample : route.path) {
                if (other == peer && sample.distance < parkedFrom) continue;
                if (path.conflict(new Sample(sample.point, Vec3.ZERO, 0), cleared) != null) return false;
            }
        }
        return true;
    }

    static boolean clearedForReturn(Train train, Train peer, NavigationTrips.Plan plan) {
        var route = decode(plan);
        var through = components().routes.get(peer);
        if (through != null && valid(peer, through)
            && entrance(route, 0, through, tail(peer, through), route.length) != null) return false;
        var obstacles = bodies(train, route.dimension);
        for (var entry : obstacles.grid.segments.entrySet()) {
            if (entry.getKey() == train) continue;
            for (var body : entry.getValue()) {
                for (var sample : route.path) {
                    if (body.owner != peer && sample.distance > RESUME_GAP) break;
                    if (body.near(sample.point)) return false;
                }
            }
        }
        return true;
    }

    static void limitNavigation(Train train) {
        if (!(train.navigation.destination instanceof RemoteTrackDestination) || train.graph == null
            || train.carriages.isEmpty()) return;
        if (NavigationTrips.heldForPassing(train)) {
            MotionResolver.hold(train, CallJourney.StopReason.TRAIN);
            return;
        }
        int direction = train.navigation.destinationBehindTrain ? -1 : 1;
        if (train.speed != 0) direction = train.speed < 0 ? -1 : 1;
        double maximum = speedLimit(train, direction, Math.abs(train.speed),
            Math.abs(train.navigation.distanceToDestination), null, null);
        var trip = NavigationTrips.activeTrip(train);
        if (trip != null && trip.passing != null) maximum = Math.min(maximum, 0.25);
        MotionResolver.limit(train, direction, maximum, CallJourney.StopReason.TRAIN);
    }

    static double speedLimit(Train train, int direction, double speed, double remaining, Obstacles obstacles,
                             SignalControl.Scan signals) {
        var front = CallJourney.front(train, direction);
        if (front.edge == null || front.node1 == null || front.edge.isInterDimensional()) return 0;
        boolean navigation = train.navigation.destination instanceof RemoteTrackDestination;
        if (!navigation) components().cruising.add(train);
        var dimension = front.node1.getLocation().getDimension();
        if (obstacles == null || obstacles.dimension != dimension) obstacles = bodies(train, dimension);
        double acceleration = Math.max(0.001, train.acceleration());
        double horizon = Math.max(MIN_LOOKAHEAD, speed * speed / (2 * acceleration) + speed + RESUME_GAP);
        if (!navigation && train.navigation.destination == null) {
            // 交通预判只越过巡航已确认出口的道岔。
            var approach = new Route(dimension, null);
            var probe = new TravellingPoint(front.node1, front.node2, front.edge, front.position, front.upsideDown);
            for (double at = 0; at < Math.min(remaining, horizon); at += 2) {
                var from = probe.getPosition(train.graph);
                if (CallJourney.advance(train.graph, probe, direction * Math.min(2, remaining - at),
                    train, null, false, signals, at) != CallJourney.StopReason.NONE) break;
                approach.add(from, probe.getPosition(train.graph));
            }
            components().routes.put(train, approach);
        }
        var state = dispatch(train);
        state.candidate = null;
        var route = components().routes.get(train);
        double clear = route != null && valid(train, route) ? conflictDistance(train, route, horizon) : horizon;
        if (obstacles.hasOthers()) {
            var scout = new TravellingPoint(front.node1, front.node2, front.edge, front.position, front.upsideDown);
            boolean preview = signals != null && train.navigation.destination == null;
            var selector = preview ? null : train.navigation.controlSignalScout();
            double end = Math.min(clear, remaining + RESUME_GAP);
            for (double at = 0; at <= end; at += 1) {
                var point = scout.getPosition(train.graph);
                var body = obstacles.firstBlocker(point);
                if (body != null) {
                    state.candidate = body.owner;
                    state.obstruction = point;
                    clear = at;
                    break;
                }
                if (clear <= at) break;
                if (preview) {
                    if (CallJourney.advance(train.graph, scout, direction, train, null, false, signals, at)
                        != CallJourney.StopReason.NONE) break;
                } else if (Math.abs(scout.travel(train.graph, direction, selector)) < 0.99
                    || scout.edge == null || scout.edge.isInterDimensional()) break;
            }
        }
        if (clear <= STOP_GAP || waiting(train) && clear < RESUME_GAP) {
            state.update(state.candidate, state.obstruction);
            return 0;
        }
        state.update(null, null);
        double available = clear - STOP_GAP;
        double safe = Math.sqrt(acceleration * acceleration + 2 * acceleration * available) - acceleration;
        return Math.min(available, safe);
    }
}
