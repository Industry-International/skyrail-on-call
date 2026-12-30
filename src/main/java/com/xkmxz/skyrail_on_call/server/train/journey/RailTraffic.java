package com.xkmxz.skyrail_on_call.server.train.journey;

import com.simibubi.create.Create;
import com.simibubi.create.content.trains.entity.Train;
import com.simibubi.create.content.trains.entity.TravellingPoint;
import com.xkmxz.skyrail_on_call.train.TrackGeometry;
import java.util.ArrayList;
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
    private static final double STOP_GAP = 16;
    private static final double RESUME_GAP = 32;
    private static final double MIN_LOOKAHEAD = 128;
    private static final Map<Train, Route> routes = new java.util.LinkedHashMap<>();
    private static final Set<Train> cruising = new HashSet<>();
    private static final Set<Train> waiting = new HashSet<>();

    private RailTraffic() {}

    private record Sample(Vec3 point, Vec3 direction, double distance) {}

    private static final class Route {
        final ResourceKey<Level> dimension;
        final RemoteTrackDestination destination;
        final Map<Long, List<Sample>> cells = new HashMap<>();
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
                cells.computeIfAbsent(cell(point, 0, 0), key -> new ArrayList<>()).add(sample);
            }
            length += span;
        }

        private static long cell(Vec3 point, int x, int z) {
            return BlockPos.asLong(((int) Math.floor(point.x) >> 3) + x, 0,
                ((int) Math.floor(point.z) >> 3) + z);
        }

        boolean conflicts(Sample sample, double cleared) {
            for (int x = -1; x <= 1; x++) {
                for (int z = -1; z <= 1; z++) {
                    var nearby = cells.get(cell(sample.point, x, z));
                    if (nearby == null) continue;
                    for (var other : nearby) {
                        if (other.distance < cleared || sample.direction.dot(other.direction) > 0.98) continue;
                        if (sample.point.distanceToSqr(other.point) <= 6.25) return true;
                    }
                }
            }
            return false;
        }
    }

    static void register(Train train, NavigationTrips.Plan plan) {
        routes.remove(train);
        waiting.remove(train);
        if (plan == null || plan.geometry().length == 0) return;
        var route = new Route(plan.destination().edge.node1.getLocation().getDimension(), plan.destination());
        var points = new ArrayList<Vec3>();
        for (var curve : TrackGeometry.decode(plan.geometry())) {
            points.clear();
            curve.sample(0.15, points::add);
            for (int i = 1; i < points.size(); i++) route.add(points.get(i - 1), points.get(i));
        }
        routes.put(train, route);
    }

    private static boolean valid(Train train, Route route) {
        return !train.invalid && Create.RAILWAYS.trains.get(train.id) == train
            && train.navigation.destination == route.destination;
    }

    public static void cleanup() {
        routes.entrySet().removeIf(entry -> !valid(entry.getKey(), entry.getValue())
            || entry.getValue().destination == null && !cruising.contains(entry.getKey()));
        waiting.removeIf(train -> train.invalid || Create.RAILWAYS.trains.get(train.id) != train
            || train.navigation.destination == null && !cruising.contains(train));
        cruising.clear();
    }

    public static void reset() {
        routes.clear();
        waiting.clear();
        cruising.clear();
    }

    public static boolean waiting(Train train) {
        return waiting.contains(train);
    }

    private static double progress(Train train, Route route) {
        if (route.destination == null) return 0;
        return Math.max(0, route.length - Math.abs(train.navigation.distanceToDestination));
    }

    private static double tail(Train train, Route route) {
        if (route.destination == null) return 0;
        double[] span = {0};
        train.forEachTravellingPointBackwards((wheel, spacing) -> span[0] += spacing);
        return progress(train, route) - span[0] - 6;
    }

    // Reserve opposing sections and crossings in dispatch order. Release behind the tail.
    private static double conflictDistance(Train train, Route route, double horizon) {
        double start = progress(train, route);
        for (var entry : routes.entrySet()) {
            var other = entry.getKey();
            if (other == train) break;
            var earlier = entry.getValue();
            if (route.dimension != earlier.dimension || !valid(other, earlier)) continue;
            double cleared = tail(other, earlier);
            int begin = 0;
            int end = route.path.size();
            while (begin < end) {
                int mid = (begin + end) >>> 1;
                if (route.path.get(mid).distance < start - 1) begin = mid + 1;
                else end = mid;
            }
            for (int i = begin; i < route.path.size(); i++) {
                var sample = route.path.get(i);
                double ahead = sample.distance - start;
                if (ahead > horizon) break;
                if (earlier.conflicts(sample, cleared)) {
                    horizon = Math.max(0, ahead);
                    break;
                }
            }
        }
        return horizon;
    }

    private record Body(Vec3 from, Vec3 delta, double lengthSq) {
        boolean near(Vec3 point) {
            double t = lengthSq == 0 ? 0 : Math.clamp(point.subtract(from).dot(delta) / lengthSq, 0, 1);
            return point.distanceToSqr(from.add(delta.scale(t))) <= 6.25;
        }
    }

    private static List<Body> bodies(Train self, ResourceKey<Level> dimension) {
        var result = new ArrayList<Body>();
        for (var train : Create.RAILWAYS.trains.values()) {
            if (train == self || train.invalid || train.graph == null) continue;
            Vec3 previous = null;
            for (var car : train.carriages) {
                var first = car.getLeadingPoint();
                var last = car.getTrailingPoint();
                if (first.edge == null || last.edge == null || first.node1 == null || last.node1 == null
                    || first.edge.isInterDimensional() || last.edge.isInterDimensional()
                    || first.node1.getLocation().getDimension() != dimension || last.node1.getLocation().getDimension() != dimension) {
                    previous = null;
                    continue;
                }
                var from = first.getPosition(train.graph);
                var to = last.getPosition(train.graph);
                if (previous != null) result.add(new Body(previous, from.subtract(previous), previous.distanceToSqr(from)));
                result.add(new Body(from, to.subtract(from), from.distanceToSqr(to)));
                previous = to;
            }
        }
        return result;
    }

    public static boolean canSpawn(ServerLevel level, List<Vec3> path) {
        var bodies = bodies(null, level.dimension());
        for (var point : path) {
            for (var body : bodies) if (body.near(point)) return false;
        }
        for (var entry : routes.entrySet()) {
            var route = entry.getValue();
            var train = entry.getKey();
            if (level.dimension() != route.dimension || !valid(train, route)) continue;
            double cleared = tail(train, route);
            for (var point : path) {
                if (route.conflicts(new Sample(point, Vec3.ZERO, 0), cleared)) return false;
            }
        }
        return true;
    }

    public static void limitNavigation(Train train) {
        if (!(train.navigation.destination instanceof RemoteTrackDestination) || train.graph == null
            || train.carriages.isEmpty()) return;
        int direction = train.navigation.destinationBehindTrain ? -1 : 1;
        if (train.speed != 0) direction = train.speed < 0 ? -1 : 1;
        double speed = limit(train, direction, Math.abs(train.speed), Math.abs(train.navigation.distanceToDestination));
        train.speed = direction * speed;
    }

    static double limit(Train train, int direction, double speed, double remaining) {
        var front = CallJourney.front(train, direction);
        if (front.edge == null || front.node1 == null || front.edge.isInterDimensional()) return 0;
        boolean navigation = train.navigation.destination instanceof RemoteTrackDestination;
        if (!navigation) cruising.add(train);
        var dimension = front.node1.getLocation().getDimension();
        var obstacles = bodies(train, dimension);
        double acceleration = Math.max(0.001, train.acceleration());
        double horizon = Math.max(MIN_LOOKAHEAD, speed * speed / (2 * acceleration) + speed + RESUME_GAP);
        if (!navigation && train.navigation.destination == null) {
            // Unscheduled cruising stops at ambiguous junctions, just like CallJourney.
            var approach = new Route(dimension, null);
            var probe = new TravellingPoint(front.node1, front.node2, front.edge, front.position, front.upsideDown);
            for (double at = 0; at < Math.min(remaining, horizon); at += 2) {
                var from = probe.getPosition(train.graph);
                if (!CallJourney.followTrack(train.graph, probe, direction * Math.min(2, remaining - at))) break;
                approach.add(from, probe.getPosition(train.graph));
            }
            routes.put(train, approach);
        }
        var route = routes.get(train);
        double clear = route != null && valid(train, route) ? conflictDistance(train, route, horizon) : horizon;
        if (!obstacles.isEmpty()) {
            var scout = new TravellingPoint(front.node1, front.node2, front.edge, front.position, front.upsideDown);
            var selector = train.navigation.controlSignalScout();
            double end = Math.min(clear, remaining + RESUME_GAP);
            for (double at = 0; at <= end; at += 1) {
                var point = scout.getPosition(train.graph);
                for (var body : obstacles) {
                    if (body.near(point)) {
                        clear = at;
                        break;
                    }
                }
                if (clear <= at || Math.abs(scout.travel(train.graph, direction, selector)) < 0.99
                    || scout.edge == null || scout.edge.isInterDimensional()) break;
            }
        }
        if (clear <= STOP_GAP || waiting.contains(train) && clear < RESUME_GAP) {
            waiting.add(train);
            return 0;
        }
        waiting.remove(train);
        double available = clear - STOP_GAP;
        double safe = Math.sqrt(acceleration * acceleration + 2 * acceleration * available) - acceleration;
        return Math.min(speed, Math.min(available, safe));
    }
}
