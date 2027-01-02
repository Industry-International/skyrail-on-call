package com.xkmxz.skyrail_on_call.server.train.lifecycle;

import static com.xkmxz.skyrail_on_call.server.train.lifecycle.LoadedChunks.hasLoadedChunk;

import com.simibubi.create.Create;
import com.simibubi.create.content.trains.entity.Carriage;
import com.simibubi.create.content.trains.entity.CarriageBogey;
import com.simibubi.create.content.trains.entity.TravellingPoint;
import com.simibubi.create.content.trains.graph.TrackEdge;
import com.simibubi.create.content.trains.graph.TrackGraph;
import com.simibubi.create.content.trains.graph.TrackGraphHelper;
import com.simibubi.create.content.trains.station.GlobalStation;
import com.simibubi.create.content.trains.track.ITrackBlock;
import com.xkmxz.skyrail_on_call.server.callsign.StationBindings;
import net.minecraft.core.GlobalPos;
import com.xkmxz.skyrail_on_call.server.train.journey.ApproachRoute;
import com.xkmxz.skyrail_on_call.server.train.journey.CallJourney;
import com.xkmxz.skyrail_on_call.train.TrackGeometry;
import com.xkmxz.skyrail_on_call.train.template.TrainTemplate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

public record TrainPlacement(TrackGraph graph, List<Unit> units, List<Integer> carriageSpacing,
                             List<Vec3> route, List<AABB> spaces) {
    private static final double TRACK_STEP = 0.5;

    public record Unit(TrainTemplate template, List<TravellingPoint> wheels) {
        Carriage carriage() {
            var leading = template.leading();
            var trailing = template.trailing();
            var front = new CarriageBogey(leading.block(), false, leading.data().copy(), wheels.get(0), wheels.get(1));
            var rear = new CarriageBogey(trailing.block(), false, trailing.data().copy(), wheels.get(2), wheels.get(3));
            return new Carriage(front, rear, template.bogeySpacing());
        }

        void addSpaces(TrackGraph graph, List<AABB> body, List<AABB> spaces) {
            // Create positions the body at the front bogey and uses both bogey centres for yaw and pitch.
            Vec3 front = wheels.get(0).getPosition(graph).lerp(wheels.get(1).getPosition(graph), 0.5);
            Vec3 rear = wheels.get(2).getPosition(graph).lerp(wheels.get(3).getPosition(graph), 0.5);
            Vec3 forward = front.subtract(rear).normalize();
            Vec3 right = forward.cross(new Vec3(0, 1, 0)).normalize();
            Vec3 up = right.cross(forward);
            for (AABB box : body) {
                Vec3 localCenter = box.getCenter();
                Vec3 center = front.add(forward.scale(localCenter.x))
                    .add(up.scale(localCenter.y)).add(right.scale(localCenter.z));
                double x = halfExtent(box, forward.x, up.x, right.x);
                double y = halfExtent(box, forward.y, up.y, right.y);
                double z = halfExtent(box, forward.z, up.z, right.z);
                spaces.add(new AABB(center.x - x, center.y - y, center.z - z,
                    center.x + x, center.y + y, center.z + z));
            }
        }

        private static double halfExtent(AABB box, double forward, double up, double lateral) {
            return 0.5 * (box.getXsize() * Math.abs(forward) + box.getYsize() * Math.abs(up)
                + box.getZsize() * Math.abs(lateral));
        }
    }

    public record TrackAnchor(TrackGraph graph, Direction forward, TravellingPoint point, GlobalStation platform) {
        public boolean allows(int side) {
            return platform == null || platform.canApproachFrom(side > 0 ? point.node2 : point.node1);
        }
    }

    // 保留原来的正轴约定，进站方向单独由 Create 的站台决定。
    public static TrackAnchor stopAnchor(ServerLevel level, GlobalPos sign, BlockPos track) {
        var bindings = StationBindings.get(level);
        var link = bindings.at(sign.pos());
        if (link == null) return trackAnchor(level, track);
        if (!link.track().equals(track)) return null;
        var graph = bindings.graph(link);
        return graph == null ? null : platformAnchor(graph, link.station(graph));
    }

    public static TrackAnchor platformAnchor(TrackGraph graph, GlobalStation platform) {
        if (platform == null || platform.assembling || platform.edgeLocation == null) return null;
        var nodes = platform.edgeLocation.map(graph::locateNode);
        // 轨道变更后 locateNode 可能返回空节点。
        //noinspection ConstantValue
        if (nodes.getFirst() == null || nodes.getSecond() == null) return null;
        var edge = graph.getConnection(nodes);
        if (edge == null || edge.isInterDimensional() || edge.getLength() <= 0) return null;
        double position = platform.getLocationOn(edge);
        var axis = edge.getDirectionAt(position);
        Direction forward = Math.abs(axis.x) >= Math.abs(axis.z) ? Direction.EAST : Direction.SOUTH;
        var point = new TravellingPoint(edge.node1, edge.node2, edge, position, false);
        if (axis.dot(Vec3.atLowerCornerOf(forward.getNormal())) < 0) point = reverse(graph, point);
        return point == null ? null : new TrackAnchor(graph, forward, point, platform);
    }

    public static TrackAnchor trackAnchor(ServerLevel level, BlockPos trackPos) {
        if (!hasLoadedChunk(level, trackPos)) {
            return null;
        }
        var state = level.getBlockState(trackPos);
        if (!(state.getBlock() instanceof ITrackBlock track)) {
            return null;
        }
        List<Vec3> axes = track.getTrackAxes(level, trackPos, state);
        if (axes.size() != 1) {
            return null;
        }
        Vec3 axis = axes.getFirst();
        var location = TrackGraphHelper.getGraphLocationAt(level, trackPos,
            Direction.AxisDirection.POSITIVE, axis);
        if (location == null) {
            return null;
        }
        TrackGraph graph = location.graph;
        var nodes = location.edge.map(graph::locateNode);
        var edge = graph.getConnection(nodes);
        if (edge == null || edge.isInterDimensional() || edge.getLength() <= 0) {
            return null;
        }
        Direction forward = Math.abs(axis.x) >= Math.abs(axis.z) ? Direction.EAST : Direction.SOUTH;
        TravellingPoint point = new TravellingPoint(nodes.getFirst(), nodes.getSecond(), edge, location.position, false);
        if (edge.getDirectionAt(location.position).dot(Vec3.atLowerCornerOf(forward.getNormal())) < 0) {
            point = reverse(graph, point);
        }
        return point == null ? null : new TrackAnchor(graph, forward, point, null);
    }

    static TravellingPoint copy(TravellingPoint point) {
        return new TravellingPoint(point.node1, point.node2, point.edge, point.position, point.upsideDown);
    }

    static TravellingPoint reverse(TrackGraph graph, TravellingPoint point) {
        var edge = graph.getConnectionsFrom(point.node2).get(point.node1);
        return edge == null ? null : new TravellingPoint(point.node2, point.node1, edge,
            (1 - point.position / point.edge.getLength()) * edge.getLength(), point.upsideDown);
    }

    static TravellingPoint onEdge(TrackEdge edge, double fraction) {
        return new TravellingPoint(edge.node1, edge.node2, edge, fraction * edge.getLength(), false);
    }

    record FormationLayout(List<Integer> offsets, List<Integer> spacing, List<List<AABB>> collisionBoxes,
                           int min, int max) {}

    static FormationLayout layout(ServerLevel level, List<TrainTemplate> formation) {
        var offsets = new ArrayList<Integer>();
        var spacing = new ArrayList<Integer>();
        int rear = 0;
        int min = Integer.MAX_VALUE;
        int max = Integer.MIN_VALUE;
        for (TrainTemplate template : formation) {
            int offset = 0;
            if (!offsets.isEmpty()) {
                TrainTemplate previous = formation.get(offsets.size() - 1);
                int gap = template.frontBodyOffset() - previous.rearBodyOffset() - previous.bogeySpacing() + 2;
                spacing.add(gap);
                offset = rear - gap;
            }
            offsets.add(offset);
            rear = offset - template.bogeySpacing();
            min = Math.min(min, offset + template.minTrackOffset());
            max = Math.max(max, offset + template.maxTrackOffset());
        }
        var byTemplate = new IdentityHashMap<TrainTemplate, List<AABB>>();
        var collisionBoxes = formation.stream()
            .map(template -> byTemplate.computeIfAbsent(template, part -> TemplateContraptions.collisionBoxes(part, level)))
            .toList();
        return new FormationLayout(offsets, spacing, collisionBoxes, min, max);
    }

    static TrainPlacement resolve(ServerLevel level, TrackGraph graph, TravellingPoint source,
                                  List<TrainTemplate> formation, FormationLayout layout) {
        return new LayoutCursor().resume(level, graph, source, formation, layout, ApproachRoute.EMPTY, null, null);
    }

    record Failure(String part, String reason, String detail) {}

    static final class LayoutCursor {
        private final List<Vec3> route = new ArrayList<>();
        private final List<Unit> units = new ArrayList<>();
        private final List<AABB> spaces = new ArrayList<>();
        private TravellingPoint scout;
        private double offset;
        private boolean deferred;

        boolean deferred() {
            return deferred;
        }

        TrainPlacement resume(ServerLevel level, TrackGraph graph, TravellingPoint source,
                              List<TrainTemplate> formation, FormationLayout layout, ApproachRoute approach,
                              java.util.function.Consumer<Failure> log, DispatchBudget budget) {
            deferred = false;
            String invalid = null;
            if (Create.RAILWAYS.trackNetworks.get(graph.id) != graph) invalid = "GRAPH_CHANGED";
            else if (graph.getConnectionsFrom(source.node1).get(source.node2) != source.edge) invalid = "EDGE_CHANGED";
            else if (!level.dimension().equals(source.node1.getLocation().getDimension())) invalid = "DIMENSION";
            if (invalid != null) {
                if (log != null) log.accept(new Failure("part=SOURCE", invalid, ""));
                return null;
            }

            if (scout == null) {
                double halfWheelSpacing = formation.getFirst().leading().halfSpacing();
                scout = copy(source);
                route.add(scout.getPosition(graph));
                double front = Math.max(layout.max(), halfWheelSpacing);
                var frontStop = walkUntilStop(graph, scout, front, route, approach);
                if (frontStop != null) {
                    if (log != null) log.accept(frontStop.failure("part=FRONT_MARGIN", front));
                    return null;
                }
                java.util.Collections.reverse(route);
                scout = copy(source);
            }
            for (int index = units.size(); index < formation.size(); index++) {
                if (budget != null && !budget.timeLeft()) {
                    deferred = true;
                    return null;
                }
                TrainTemplate template = formation.get(index);
                double bogey = layout.offsets().get(index);
                var wheels = new ArrayList<TravellingPoint>(4);
                double rear = bogey - template.bogeySpacing();
                double first = template.leading().halfSpacing();
                double last = template.trailing().halfSpacing();
                for (double wheel : new double[] {bogey + first, bogey - first, rear + last, rear - last}) {
                    var point = wheel > 0 ? copy(source) : scout;
                    var stop = walkUntilStop(graph, point, wheel > 0 ? wheel : wheel - offset, wheel > 0 ? null : route,
                        wheel > 0 ? approach : ApproachRoute.EMPTY);
                    if (stop != null) {
                        if (log != null) {
                            int number = wheels.size() + 1;
                            String part = "part=WHEEL car=" + (index + 1) + " wheel=" + number
                                + " bogey=" + (number <= 2 ? "FRONT" : "REAR")
                                + " axle=" + (number % 2 == 1 ? "FRONT" : "REAR") + " template=" + template.name();
                            log.accept(stop.failure(part, wheel));
                        }
                        return null;
                    }
                    if (wheel <= 0) offset = wheel;
                    wheels.add(copy(point));
                }
                var unit = new Unit(template, List.copyOf(wheels));
                units.add(unit);
                unit.addSpaces(graph, layout.collisionBoxes().get(index), spaces);
            }
            if (layout.min() < offset) {
                var tailStop = walkUntilStop(graph, scout, layout.min() - offset, route, ApproachRoute.EMPTY);
                if (tailStop != null) {
                    if (log != null) log.accept(tailStop.failure("part=REAR_MARGIN", layout.min()));
                    return null;
                }
            }
            for (var pos : route) {
                if (!level.getWorldBorder().isWithinBounds(BlockPos.containing(pos))) {
                    if (log != null) log.accept(new Failure("part=ROUTE", "BORDER", "stop=" + pos));
                    return null;
                }
            }
            return new TrainPlacement(graph, List.copyOf(units), List.copyOf(layout.spacing()),
                List.copyOf(route), List.copyOf(spaces));
        }

    }

    long[] boardingGeometry(TravellingPoint anchor, TravellingPoint wheel, boolean backwards) {
        var start = backwards ? reverse(graph, anchor) : anchor;
        var end = backwards ? reverse(graph, wheel) : wheel;
        if (start == null || end == null) return new long[0];

        var curves = new ArrayList<TrackGeometry>();
        var visited = new HashSet<TrackEdge>();
        TrackEdge edge = start.edge;
        double from = start.position;
        while (edge != null && !edge.isInterDimensional() && visited.add(edge) && curves.size() < 8192) {
            double length = edge.getLength();
            if (length <= 0) break;
            boolean last = edge == end.edge && end.position >= from - 1e-6;
            double to = last ? end.position : length;
            if (to > from) {
                curves.add(TrackGeometry.of(graph, edge, Math.clamp(from / length, 0, 1), Math.clamp(to / length, 0, 1)));
            }
            if (last) return TrackGeometry.encode(curves);

            // Placement only advances through a single valid continuation.
            TrackEdge next = null;
            for (var candidate : graph.getConnectionsFrom(edge.node2).values()) {
                if (candidate.node2 == edge.node1 || !edge.canTravelTo(candidate)) continue;
                if (next != null) return new long[0];
                next = candidate;
            }
            edge = next;
            from = 0;
        }
        return new long[0];
    }

    @SuppressWarnings("BooleanMethodIsAlwaysInverted")
    static boolean walk(TrackGraph graph, TravellingPoint scout, double distance, List<Vec3> route) {
        return walkUntilStop(graph, scout, distance, route, ApproachRoute.EMPTY) == null;
    }

    private record WalkStop(CallJourney.StopReason reason, double remaining, Vec3 position) {
        Failure failure(String part, double target) {
            return new Failure(part, reason.name(), "targetOffset=" + target + " lastOffset=" + (target - remaining)
                + " remaining=" + Math.abs(remaining) + " stop=" + position);
        }
    }

    private static WalkStop walkUntilStop(TrackGraph graph, TravellingPoint scout, double distance, List<Vec3> route,
                                          ApproachRoute approach) {
        double remaining = Math.abs(distance);
        while (remaining > 1e-6) {
            double step = Math.min(TRACK_STEP, remaining);
            var reason = CallJourney.advance(graph, scout, Math.copySign(step, distance), approach);
            if (reason != CallJourney.StopReason.NONE) {
                return new WalkStop(reason, Math.copySign(remaining, distance), scout.getPosition(graph));
            }
            if (route != null) {
                route.add(scout.getPosition(graph));
            }
            remaining -= step;
        }
        return null;
    }
}
