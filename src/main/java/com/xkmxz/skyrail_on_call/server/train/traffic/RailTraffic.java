package com.xkmxz.skyrail_on_call.server.train.traffic;

import static com.xkmxz.skyrail_on_call.server.train.runtime.TrainRuntime.components;

import com.simibubi.create.content.trains.entity.Train;
import com.simibubi.create.content.trains.entity.TravellingPoint;
import com.xkmxz.skyrail_on_call.config.Config.Performance;
import com.xkmxz.skyrail_on_call.server.train.component.TrafficComponents;
import com.xkmxz.skyrail_on_call.server.train.journey.CallJourney;
import com.xkmxz.skyrail_on_call.server.train.lifecycle.TemporaryTrains;
import com.xkmxz.skyrail_on_call.server.train.motion.ConstraintSource;
import com.xkmxz.skyrail_on_call.server.train.motion.MotionResolver;
import com.xkmxz.skyrail_on_call.server.train.navigation.NavigationTrips;
import com.xkmxz.skyrail_on_call.server.train.navigation.RemoteTrackDestination;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainIdentity;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainChange;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainRuntime;
import com.xkmxz.skyrail_on_call.server.train.safety.TrainBodyGrid;
import com.xkmxz.skyrail_on_call.server.train.safety.TrainSafety;
import com.xkmxz.skyrail_on_call.server.train.signal.SignalControl;
import com.xkmxz.skyrail_on_call.train.TrackGeometry;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/** Server-thread traffic control. A route is valid only for the navigation that acquired it. */
public final class RailTraffic {
    private static final int MEETINGS_PER_ROUND = 4;
    private static final int CYCLES_PER_ROUND = 2;
    private static final double STOP_GAP = 16;
    private static final double RESUME_GAP = 32;
    private static final double MIN_LOOKAHEAD = 128;

    private static final Comparator<Train> PRIORITY = Comparator
        .comparingInt((Train train) -> components().traffic.dispatch(train).priority()).reversed()
        .thenComparingLong(train -> components().traffic.dispatch(train).order);

    private static Dispatch dispatch(Train train) {
        return components().traffic.require(train, state -> state.loaded = TemporaryTrains.hasPassengers(train));
    }

    private RailTraffic() {}

    private record Sample(Vec3 point, Vec3 direction, double distance) {}

    public static final class Route {
        final ResourceKey<Level> dimension;
        final RemoteTrackDestination destination;
        private Long2ObjectOpenHashMap<List<Sample>> cells;
        long order;
        double minY = Double.POSITIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY;
        double minX = Double.POSITIVE_INFINITY, minZ = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;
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
                minY = Math.min(minY, point.y);
                maxY = Math.max(maxY, point.y);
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
                || sample.point.y < minY - 2.5 || sample.point.y > maxY + 2.5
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

    public static void register(Train train, NavigationTrips.Plan plan) {
        TrainRuntime.changed(train, TrainChange.ROUTE);
        components().traffic.routes.remove(train);
        components().traffic.forget(train);
        if (plan == null || plan.geometry().length == 0) return;
        dispatch(train);
        components().traffic.routes.put(train, decode(plan));
    }

    private static Route decode(NavigationTrips.Plan plan) {
        var route = new Route(plan.destination().dimension(), plan.destination());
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

    public static void cleanup(TrafficComponents traffic) {
        traffic.routes.removeIf((train, route) -> !valid(train, route)
            || route.destination == null && !traffic.isCruising(train));
        traffic.clearCruising();
        for (var train : List.copyOf(traffic.dispatched())) {
            if (!traffic.routes.containsKey(train)) {
                traffic.forget(train);
                continue;
            }
            var state = traffic.dispatch(train);
            if (traffic.tick() - state.lastCheck > 1) state.update(null, null);
            if (state.blocker != null && !TrainIdentity.isCurrent(state.blocker)) state.update(null, null);
            if (state.candidate != null && !TrainIdentity.isCurrent(state.candidate)) state.candidate = null;
            state.updateDependency(SignalControl.blockers(train));
            if (traffic.tick() % 20 == 0) state.loaded = TemporaryTrains.hasPassengers(train);
        }
        traffic.advance();
        if (traffic.tick() % Performance.MEETINGS.get() == 0) planMeeting();
        if (traffic.tick() % Performance.CYCLES.get() == 0) resolveCycles();
    }

    // Avoid a point inside the shared run, leaving both common approaches accessible.
    private static void planMeeting() {
        var traffic = components().traffic;
        int checked = 0;
        for (var train : traffic.routes.meetingOrder()) {
            if (checked >= MEETINGS_PER_ROUND) break;
            var state = traffic.dispatch(train);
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
                var moving = trainWaiting ? traffic.dispatch(peer) : state;
                var stopped = trainWaiting ? train : peer;
                if (moving.deferredPeer == stopped && traffic.tick() < moving.nextDetour) continue;
                moving.deferredPeer = stopped;
                moving.nextDetour = traffic.tick() + 100;
            } else {
                state.checkedDetours.add(peer);
                traffic.dispatch(peer).checkedDetours.add(train);
            }
            checked++;
            traffic.routes.meetingChecked(route);
            var blocked = meetingPoint(route, progress(train, route), other, progress(peer, other));
            if (blocked == null) continue;
            boolean yield = PRIORITY.compare(train, peer) > 0;
            if (tryDetour(yield ? train : peer, blocked) || tryDetour(yield ? peer : train, blocked)) return;
            if (waiting) continue;
            // Both approaches belong to the same uninterrupted single-track section.
            state.singleTrack.add(peer);
            traffic.dispatch(peer).singleTrack.add(train);
        }
    }

    private static boolean tryDetour(Train train, Vec3 blocked) {
        return !SignalControl.deferPassing(train) && NavigationTrips.reroute(train, blocked, Set.of());
    }

    private static Vec3 meetingPoint(Route route, double start, Route other, double peerStart) {
        int first = -1;
        for (int i = firstSample(route, start); i <= route.path.size(); i++) {
            if (i < route.path.size()) {
                var sample = route.path.get(i);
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

    public static boolean waiting(Train train) {
        var state = components().traffic.dispatch(train);
        return (state != null && state.blocker != null) || TrainSafety.held(train);
    }

    private record Visit(Train train, java.util.Iterator<Train> peers) {}

    private static void resolveCycles() {
        var traffic = components().traffic;
        // 同时保留车身和信号依赖。仅当前搜索栈中的回边构成互锁。
        var seen = new HashSet<Train>();
        var path = new ArrayList<Visit>();
        var positions = new HashMap<Train, Integer>();
        int attempted = 0;
        var starts = new ArrayList<Train>();
        int offset = 0;
        for (var train : traffic.dispatched()) {
            var state = traffic.dispatch(train);
            if (!state.ready(train)) continue;
            if (state.order < traffic.cycleCursor()) offset++;
            starts.add(train);
        }
        java.util.Collections.rotate(starts, -offset);
        for (var start : starts) {
            var first = traffic.dispatch(start);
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
                var state = traffic.dispatch(next);
                if (state == null || !state.ready(next)) continue;
                var begin = positions.get(next);
                if (begin != null) {
                    var cycle = path.subList(begin, path.size());
                    var peers = new HashMap<Train, Train>();
                    for (int i = 0; i + 1 < cycle.size(); i++) {
                        peers.put(cycle.get(i).train, cycle.get(i + 1).train);
                    }
                    peers.put(visit.train, next);
                    traffic.resumeCyclesAfter(first.order);
                    if (unlock(cycle, peers)) return;
                    if (++attempted >= CYCLES_PER_ROUND) return;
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
            var state = components().traffic.dispatch(member);
            if (!state.ready(member)) return false;
        }
        var members = new ArrayList<>(peers.keySet());
        members.sort(PRIORITY.reversed());
        for (var member : members) {
            var state = components().traffic.dispatch(member);
            state.retryAt = components().traffic.tick() + 100L * (1L << Math.min(3, state.attempts++));
        }
        for (var member : members) {
            var state = components().traffic.dispatch(member);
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

    public static double span(Train train) {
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
        var self = components().traffic.dispatch(train);
        var peer = components().traffic.dispatch(other);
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

    private static int firstSample(Route route, double distance) {
        int begin = 0;
        int end = route.path.size();
        while (begin < end) {
            int mid = (begin + end) >>> 1;
            if (route.path.get(mid).distance < distance) begin = mid + 1;
            else end = mid;
        }
        return begin;
    }

    // 只查询本次入口检测会访问的采样区间，已在让行的对象仍交给入口检测撤销。
    private static Iterable<Train> approaching(RouteIndex routes, Route route, double start, double horizon,
                                              Set<Train> yielding) {
        if (routes.small() || route.path.isEmpty() || (start <= 1 && horizon >= route.length))
            return routes.nearby(route, yielding);
        double minX = Double.POSITIVE_INFINITY, maxX = Double.NEGATIVE_INFINITY;
        double minY = Double.POSITIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY;
        double minZ = Double.POSITIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;
        for (int i = firstSample(route, start - 1); i < route.path.size(); i++) {
            var sample = route.path.get(i);
            if (sample.distance - start > horizon) break;
            var point = sample.point;
            minX = Math.min(minX, point.x);
            maxX = Math.max(maxX, point.x);
            minY = Math.min(minY, point.y);
            maxY = Math.max(maxY, point.y);
            minZ = Math.min(minZ, point.z);
            maxZ = Math.max(maxZ, point.z);
        }
        if (minX > maxX) return routes.nearby(route, yielding);
        return routes.nearby(route.dimension, minX, maxX, minY, maxY, minZ, maxZ, yielding);
    }

    private static Sample entrance(Route route, double start, Route other, double cleared, double horizon) {
        if (route.maxX + 2.5 < other.minX || other.maxX + 2.5 < route.minX
            || route.maxZ + 2.5 < other.minZ || other.maxZ + 2.5 < route.minZ) return null;
        int begin = firstSample(route, start - 1);
        for (int i = begin; i < route.path.size(); i++) {
            var sample = route.path.get(i);
            if (sample.distance - start > horizon) break;
            if (other.conflict(sample, cleared) != null) return sample;
        }
        return null;
    }

    private static double conflictDistance(Train train, Route route, double horizon) {
        var state = components().traffic.dispatch(train);
        state.obstruction = null;
        state.candidate = null;
        double start = progress(train, route);
        var trip = NavigationTrips.activeTrip(train);
        var routes = components().traffic.routes;
        for (var other : approaching(routes, route, start, horizon, state.yieldsTo)) {
            var peer = routes.get(other);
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

    public static boolean canSpawn(ServerLevel level, List<Vec3> path) {
        return clearStop(level, path, null);
    }

    public static boolean clearStop(ServerLevel level, List<Vec3> path, Train selected) {
        if (path.isEmpty()) return true;
        var bodies = TrainBodyGrid.bodies(selected, level.dimension());
        for (var point : path) {
            if (bodies.blockingTrain(point) != null) return false;
        }
        var routes = components().traffic.routes;
        for (var train : routes.nearby(level.dimension(), path)) {
            if (train == selected) continue;
            var route = routes.get(train);
            if (level.dimension() != route.dimension || !valid(train, route)) continue;
            double cleared = tail(train, route);
            for (var point : path) {
                if (route.conflict(new Sample(point, Vec3.ZERO, 0), cleared) != null) return false;
            }
        }
        return true;
    }

    static boolean onRoute(Train train, Vec3 point) {
        var route = components().traffic.routes.get(train);
        return route != null && valid(train, route)
            && route.conflict(new Sample(point, Vec3.ZERO, 0), progress(train, route)) != null;
    }

    static boolean clearForRetreat(Train train, Train peer, NavigationTrips.Plan plan) {
        var route = decode(plan);
        var through = components().traffic.routes.get(peer);
        if (through == null || !valid(peer, through) || route.path.isEmpty()) return false;
        double parkedFrom = route.length - span(train) - 8;
        var obstacles = TrainBodyGrid.bodies(train, route.dimension);
        for (var sample : route.path) {
            if (obstacles.blockingTrain(sample.point) != null) return false;
        }
        var routes = components().traffic.routes;
        for (var other : routes.nearby(route, Set.of())) {
            var path = routes.get(other);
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
        var through = components().traffic.routes.get(peer);
        if (through != null && valid(peer, through)
            && entrance(route, 0, through, tail(peer, through), route.length) != null) return false;
        var obstacles = TrainBodyGrid.bodies(train, route.dimension);
        for (var sample : route.path) {
            if (sample.distance <= RESUME_GAP) {
                if (obstacles.blockingTrain(sample.point) != null) return false;
            } else if (obstacles.near(peer, sample.point)) return false;
        }
        return true;
    }

    public static void limitNavigation(Train train) {
        if (!(train.navigation.destination instanceof RemoteTrackDestination) || train.graph == null
            || train.carriages.isEmpty()) return;
        if (NavigationTrips.heldForPassing(train)) {
            MotionResolver.hold(train, CallJourney.StopReason.TRAIN, ConstraintSource.PASSING);
            return;
        }
        int direction = train.navigation.destinationBehindTrain ? -1 : 1;
        if (train.speed != 0) direction = train.speed < 0 ? -1 : 1;
        double maximum = speedLimit(train, direction, Math.abs(train.speed),
            Math.abs(train.navigation.distanceToDestination), null, null);
        var trip = NavigationTrips.activeTrip(train);
        MotionResolver.limit(train, direction, maximum, CallJourney.StopReason.TRAIN, ConstraintSource.TRAFFIC);
        if (trip != null && trip.isPassing())
            MotionResolver.limit(train, direction, 0.25, CallJourney.StopReason.TRAIN, ConstraintSource.PASSING);
    }

    public static double speedLimit(Train train, int direction, double speed, double remaining, TrainBodyGrid.Obstacles obstacles,
                             SignalControl.Scan signals) {
        var front = CallJourney.front(train, direction);
        if (front.edge == null || front.node1 == null || front.edge.isInterDimensional()) return 0;
        boolean navigation = train.navigation.destination instanceof RemoteTrackDestination;
        if (!navigation) components().traffic.markCruising(train);
        var dimension = front.node1.getLocation().getDimension();
        if (obstacles == null || obstacles.dimension != dimension) obstacles = TrainBodyGrid.bodies(train, dimension);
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
            components().traffic.routes.put(train, approach);
        }
        var state = dispatch(train);
        state.candidate = null;
        var route = components().traffic.routes.get(train);
        double clear = route != null && valid(train, route) ? conflictDistance(train, route, horizon) : horizon;
        if (obstacles.hasOthers()) {
            var scout = new TravellingPoint(front.node1, front.node2, front.edge, front.position, front.upsideDown);
            boolean preview = signals != null && train.navigation.destination == null;
            var selector = preview ? null : train.navigation.controlSignalScout();
            double end = Math.min(clear, remaining + RESUME_GAP);
            for (double at = 0; at <= end; at += 1) {
                var point = scout.getPosition(train.graph);
                var blocker = obstacles.blockingTrain(point);
                if (blocker != null) {
                    state.candidate = blocker;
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
