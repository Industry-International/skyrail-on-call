package com.xkmxz.skyrail_on_call.server.train.signal;

import static com.xkmxz.skyrail_on_call.server.train.runtime.TrainRuntime.components;

import com.simibubi.create.Create;
import com.simibubi.create.content.trains.entity.Train;
import com.simibubi.create.content.trains.entity.TravellingPoint;
import com.simibubi.create.content.trains.graph.EdgePointType;
import com.simibubi.create.content.trains.graph.TrackEdge;
import com.simibubi.create.content.trains.graph.TrackGraph;
import com.simibubi.create.content.trains.graph.TrackNode;
import com.simibubi.create.content.trains.signal.SignalBlock.SignalType;
import com.simibubi.create.content.trains.signal.SignalBoundary;
import com.simibubi.create.content.trains.signal.SignalEdgeGroup;
import com.simibubi.create.content.trains.station.GlobalStation;
import com.xkmxz.skyrail_on_call.config.Config.Signal;
import com.xkmxz.skyrail_on_call.config.Config.Performance;
import com.xkmxz.skyrail_on_call.mixin.create.NavigationAccess;
import com.xkmxz.skyrail_on_call.server.callsign.StationBindings;
import com.xkmxz.skyrail_on_call.server.train.component.SignalComponents;
import com.xkmxz.skyrail_on_call.server.train.journey.ApproachRoute;
import com.xkmxz.skyrail_on_call.server.train.journey.CallJourney;
import com.xkmxz.skyrail_on_call.server.train.journey.ProbeTravel;
import com.xkmxz.skyrail_on_call.server.train.journey.StationStops;
import com.xkmxz.skyrail_on_call.server.train.motion.ConstraintSource;
import com.xkmxz.skyrail_on_call.server.train.motion.MotionResolver;
import com.xkmxz.skyrail_on_call.server.train.navigation.NavigationTrips;
import com.xkmxz.skyrail_on_call.server.train.navigation.RemoteTrackDestination;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainChange;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainRuntime;
import com.xkmxz.skyrail_on_call.server.train.traffic.RailTraffic;
import com.xkmxz.skyrail_on_call.train.state.JourneyState;
import com.xkmxz.skyrail_on_call.train.state.TemporaryTrain;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import javax.annotation.Nullable;
import net.createmod.catnip.data.Couple;
import net.createmod.catnip.data.Pair;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;

public final class SignalControl {
    private SignalControl() {}

    public interface TrackRevision {
        long skyrail$revision();
    }


    public static void cancelNavigation(Train train) {
        var navigation = train.navigation;
        navigation.cancelNavigation();
        TrainRuntime.changed(train, TrainChange.NAVIGATION);
        navigation.waitingForSignal = null;
        navigation.ticksWaitingForSignal = 0;
        navigation.distanceToSignal = Double.MAX_VALUE;
        ((NavigationAccess) navigation).skyrail$waitingGroups().clear();
        release(train);
    }

    private static boolean nativeWait(Train train) {
        var nav = train.navigation;
        // 保留对未解析信号引用的检查。
        //noinspection ConstantValue
        return nav.destination != null && nav.waitingForSignal != null && nav.waitingForSignal.getFirst() != null;
    }

    public static boolean waiting(Train train) {
        var scan = components().signals.get(train);
        return nativeWait(train) || scan != null && scan.passage == Passage.WAIT && scan.waitTicks > 0;
    }

    public static boolean hasWaitCandidate(Train train) {
        var scan = components().signals.get(train);
        return train.navigation.waitingForSignal != null || scan != null && scan.stopped;
    }

    public static boolean waitingAt(Train train, UUID boundary, boolean side) {
        if (nativeWait(train)) {
            var wait = train.navigation.waitingForSignal;
            return boundary.equals(wait.getFirst()) && side == wait.getSecond();
        }
        var scan = components().signals.get(train);
        return scan != null && scan.stopped && boundary.equals(scan.blocked) && side == scan.side;
    }

    @Nullable
    public static Component waitReason(Train train) {
        var scan = components().signals.get(train);
        if (scan == null || !scan.freeCruise || !scan.stopped || nativeWait(train)) return null;
        String reason = switch (scan.passage) {
            case INVALID -> "signal.invalid";
            case CLEAR -> "signal.unknown_route";
            case WAIT -> scan.obstruction;
        };
        var message = Component.translatable("skyrail_on_call.display." + reason);
        var entry = scan.blocked == null ? null : scan.graph.getPoint(EdgePointType.SIGNAL, scan.blocked);
        String from = signalPosition(entry, scan.side);
        String to = signalPosition(scan.obstacle, scan.obstacleSide);
        if (!from.isEmpty()) message.append(" @ " + from);
        if (!to.isEmpty() && !to.equals(from)) message.append((from.isEmpty() ? " @ " : " → ") + to);
        return message;
    }

    private static String signalPosition(@Nullable SignalBoundary signal, boolean side) {
        if (signal == null) return "";
        var positions = signal.blockEntities.get(side).keySet();
        return positions.isEmpty() ? "" : positions.iterator().next().toShortString();
    }

    public static int waitTicks(Train train) {
        if (nativeWait(train)) return train.navigation.ticksWaitingForSignal;
        var scan = components().signals.get(train);
        return scan == null ? 0 : scan.waitTicks;
    }

    public static boolean stoppedAtSignal(Train train) {
        if (!waiting(train) || Math.abs(train.speed) >= 0.001 || NavigationTrips.heldForPassing(train)) return false;
        // Create 会预瞄远处的红灯，也会在站台内直接等候出站许可。
        return !nativeWait(train) || train.navigation.distanceToSignal <= 0.25
            || train.currentStation != null && train.navigation.ticksWaitingForSignal > 0 && !RailTraffic.waiting(train);
    }

    public static boolean pauseTimeout(Train train) {
        return Signal.WAIT.enabled() && stoppedAtSignal(train);
    }

    public static boolean deferPassing(Train train) {
        return Signal.PASSING.enabled() && waiting(train);
    }

    // 保存实际阻塞的进路区段，交叉占用可能对应多辆车。
    public static Map<Train, Set<UUID>> blockers(Train train) {
        if (!deferPassing(train) || train.graph == null || !stoppedAtSignal(train)) return Map.of();
        var result = new HashMap<Train, Set<UUID>>();
        if (!nativeWait(train)) {
            var scan = components().signals.get(train);
            if (scan != null && scan.passage == Passage.WAIT && scan.obstacle != null) {
                addBlockers(train, scan.obstacle, scan.obstacleSide, result);
            }
            return result;
        }
        var wait = train.navigation.waitingForSignal;
        var signal = train.graph.getPoint(EdgePointType.SIGNAL, wait.getFirst());
        boolean side = wait.getSecond();
        if (signal == null || signal.isForcedRed(side)) return Map.of();
        addBlockers(train, signal, side, result);
        if (signal.types.get(side) == SignalType.CROSS_SIGNAL) {
            for (var entry : ((NavigationAccess) train.navigation).skyrail$waitingGroups().entrySet()) {
                var boundary = entry.getValue().getFirst();
                boolean toward = entry.getValue().getSecond();
                if (boundary.isForcedRed(toward) || !entry.getKey().equals(boundary.groups.get(toward))) return Map.of();
                addBlockers(train, boundary, toward, result);
            }
        }
        return result;
    }

    private static void addBlockers(Train train, SignalBoundary signal, boolean side, Map<Train, Set<UUID>> result) {
        if (signal.isForcedRed(side) || train.graph.getPoint(EdgePointType.SIGNAL, signal.id) != signal) return;
        var group = Create.RAILWAYS.signalEdgeGroups.get(signal.groups.get(side));
        if (group == null || !group.isOccupiedUnless(train)) return;
        for (var section : group.intersectingResolved) {
            for (var other : section.trains) {
                if (other != train) result.computeIfAbsent(other, key -> new HashSet<>()).add(group.id);
            }
        }
    }

    public static boolean reserved(Train train, SignalEdgeGroup group) {
        var scan = components().signals.get(train);
        return train.reservedSignalBlocks.contains(group.id) || scan != null && scan.reserve && scan.holds(group);
    }

    public static Component reservationName(Train train, SignalEdgeGroup group) {
        var scan = components().signals.get(train);
        if (scan == null || !scan.cruise || !scan.reserve) return train.name;
        boolean found = false;
        for (var r : scan.groups) {
            if (r.group == group) found = true;
            if (!found || r.cross) continue;
            var exit = signalPosition(r.signal, r.side);
            return exit.isEmpty() ? train.name : train.name.copy().append(" → " + exit);
        }
        return train.name;
    }

    public static void earlyTick(Train train) {
        var scan = components().signals.get(train);
        if (scan == null) return;
        if (train.invalid || train.derailed || scan.freeCruise && train.speed * scan.direction < 0
            || train.navigation.destination != null && (scan.freeCruise || !(train.navigation.destination instanceof RemoteTrackDestination))) {
            release(train);
            return;
        }
        if (!scan.validReservations()) {
            // 保留本刻的制动标记，防止 Create 在 tick 中恢复失速前的速度。
            if (scan.freeCruise || !scan.approach.exits().isEmpty()) {
                scan.invalidate();
            } else {
                release(train);
            }
            return;
        }
        scan.publish();
    }

    // 所有列车完成 earlyTick 后，Create 即将读取本刻位移。复核巡航和已选进站进路的预留。
    public static void beforeMovement(Train train) {
        var scan = components().signals.get(train);
        if (scan == null || !scan.freeCruise && scan.approach.exits().isEmpty()) return;
        if (train.navigation.destination != null || train.speed * scan.direction < 0) {
            release(train);
            return;
        }
        if (!scan.invalidated && !scan.validReservations()) scan.invalidate();
        if (scan.invalidated) {
            MotionResolver.hold(train, CallJourney.StopReason.SIGNAL, ConstraintSource.SIGNAL);
        }
    }

    // Create 在 Carriage.travel 中叠加车厢间距和转向架修正，按轮对的最终位移检查两端。
    public static double limitTravel(Train train, TravellingPoint point, double distance) {
        if (distance > 0 && train.graph != null && point == CallJourney.front(train, 1)) {
            var journey = ((TemporaryTrain) train).skyrail$journey();
            if (journey != null && journey.phase() == JourneyState.Phase.APPROACH
                && (journey.graphApproach() || !journey.exits().isEmpty())) {
                var route = ApproachRoute.of(train);
                var probe = new TravellingPoint(point.node1, point.node2, point.edge, point.position, point.upsideDown);
                if (!CallJourney.followRoute(train.graph, probe, distance, route)) {
                    MotionResolver.stop(train, CallJourney.StopReason.JUNCTION, ConstraintSource.SIGNAL);
                    return 0;
                }
            }
        }
        var scan = components().signals.get(train);
        if (scan == null || !scan.freeCruise || train.navigation.destination != null) return distance;
        if (scan.invalidated) return 0;
        int moving = distance > 0 ? 1 : -1;
        if (point != CallJourney.front(train, moving)) return distance;
        boolean forward = moving == scan.direction;
        if (scan.canMove(point, distance, forward)) return distance;
        if (forward) {
            scan.invalidate();
            MotionResolver.stop(train, CallJourney.StopReason.SIGNAL, ConstraintSource.SIGNAL);
        }
        return 0;
    }

    public static boolean canReroute(Train train, boolean junctionPending) {
        if (train.speed != 0 || train.navigation.destination != null || !train.reservedSignalBlocks.isEmpty()
            || NavigationTrips.heldForPassing(train)) return false;
        var scan = components().signals.get(train);
        if (scan != null && (scan.entered != null || !scan.groups.isEmpty() || scan.search != null
            || scan.uncertainEntry || scan.invalidated)) return false;
        return junctionPending || stoppedAtSignal(train) || RailTraffic.waiting(train);
    }

    public static void release(Train train) {
        components().signals.detach(train);
        TrainRuntime.changed(train, TrainChange.SIGNAL);
    }

    public static boolean blocked(SignalBoundary signal, TrackNode toward, Train train) {
        var group = Create.RAILWAYS.signalEdgeGroups.get(signal.getGroup(toward));
        return !signal.canNavigateVia(toward) || signal.isForcedRed(toward)
            || group == null || group.isOccupiedUnless(train);
    }

    public enum Passage { CLEAR, WAIT, INVALID }

    public static String describeSection(UUID id) {
        var group = Create.RAILWAYS.signalEdgeGroups.get(id);
        if (group == null) return "group=" + id + " missing";
        return "group=" + id + " fallback=" + group.fallbackGroup
            + " reserved=" + (group.reserved == null ? null : group.reserved.id)
            + " trains=" + group.trains.stream().map(train -> train.id).toList();
    }

    public static Passage spawnSection(TrackGraph graph, TravellingPoint rear) {
        var id = rear.edge.getEdgeData().getGroupAtPosition(graph, rear.position);
        if (graph.id.equals(id)) return Passage.CLEAR;
        var group = Create.RAILWAYS.signalEdgeGroups.get(id);
        if (group == null) return Passage.INVALID;
        return group.fallbackGroup || !group.isOccupiedUnless((Train) null) ? Passage.CLEAR : Passage.WAIT;
    }

    public static final class Scan implements SignalComponents.Reservation {
        @Override
        public boolean expired() {
            boolean expired = !refreshed;
            refreshed = false;
            return expired;
        }

        @Override
        public boolean stopped() {
            return stopped;
        }

        private static final Vec3 UP = new Vec3(0, 1, 0);
        private final boolean freeCruise;
        private final boolean cruise;
        private final long revision;
        private boolean stopped;
        private boolean invalidated;
        private boolean uncertainEntry;
        private UUID recoveryId;
        private Reservation recovered;
        private EntrySearch search;
        private TrackEdge expectedEdge;
        private double expectedPosition;
        private double firstCrossing = Double.POSITIVE_INFINITY;
        private boolean insideChain;
        private record Branch(TrackEdge incoming, TrackEdge outgoing) {}
        private final List<Branch> junctions = new ArrayList<>();
        private final List<Branch> distantBranches = new ArrayList<>();
        private double firstJunction = Double.POSITIVE_INFINITY;
        private ExitSearch exitSearch;
        private boolean reserveThroughExit;
        private TrackEdge recoveryEdge;
        private double recoveryPosition;
        private int confirmedJunctions;
        private final Train train;
        private final TrackGraph graph;
        private final int graphChecksum;
        private final int direction;
        private record Reservation(SignalEdgeGroup group, SignalBoundary signal, boolean side,
                                   boolean cross, double entry) {}
        private final List<Reservation> groups = new ArrayList<>();
        private final boolean reserve;
        private final boolean chain = Signal.CHAIN.enabled();
        private Passage passage = Passage.CLEAR;
        private boolean refreshed = true;
        private UUID blocked;
        private boolean side;
        private SignalBoundary obstacle;
        private String obstruction;
        private boolean obstacleSide;
        private int waitTicks;
        private int confirmed;
        private boolean atDestination;
        private Reservation entered;
        private UUID chainStart;
        private double chainEntry = Double.POSITIVE_INFINITY;

        private final ApproachRoute approach;

        public Scan(Train train, TrackGraph graph, int direction, boolean cruise) {
            this(train, graph, direction, cruise, cruise || direction < 0 ? ApproachRoute.EMPTY : ApproachRoute.of(train));
        }

        public Scan(Train train, TrackGraph graph, int direction, boolean cruise, ApproachRoute approach) {
            this(train, graph, direction, cruise, approach, false);
        }

        // 候选扫描需要排除列车自身，但不能消费当前扫描的入口搜索或发布区间预留。
        public static Scan candidate(Train train, ApproachRoute route) {
            return new Scan(train, train.graph, 1, false, route, true);
        }

        private Scan(Train train, TrackGraph graph, int direction, boolean cruise, ApproachRoute approach, boolean preview) {
            this.approach = approach;
            this.train = train;
            this.graph = graph;
            freeCruise = cruise && train != null && train.navigation.destination == null;
            this.cruise = freeCruise && chain;
            revision = ((TrackRevision) graph).skyrail$revision();
            graphChecksum = graph.getChecksum();
            this.direction = direction;
            reserve = !preview && train != null && Signal.RESERVE.enabled();
            if (preview) return;
            var previous = components().signals.get(train);
            boolean recover = reserve && chain && (previous == null || previous.groups.isEmpty());
            if (this.cruise || recover) recoverEntry(sameRoute(previous) ? previous : null);
        }

        // 占用表重建后入口 UUID 可能为空。只接受车头后方最近、方向正确且能唯一确认的入口。
        private void recoverEntry(Scan previous) {
            if (train.occupiedSignalBlocks.isEmpty()) return;
            var front = CallJourney.front(train, direction);
            if (front.edge == null || front.edge.isInterDimensional()) return;
            var current = front.edge.getEdgeData().getGroupAtPosition(graph, front.position);
            if (current == null || !train.occupiedSignalBlocks.containsKey(current)) return;
            var group = Create.RAILWAYS.signalEdgeGroups.get(current);
            if (group == null || group.fallbackGroup) return;
            var id = train.occupiedSignalBlocks.get(current);
            if (!cruise && id == null) return;
            recoveryId = id;
            if (id != null) {
                var signal = graph.getPoint(EdgePointType.SIGNAL, id);
                if (signal == null || !current.equals(signal.groups.get(true)) && !current.equals(signal.groups.get(false))) {
                    uncertainEntry = true;
                    return;
                }
                if (signal.types.get(current.equals(signal.groups.get(true))) != SignalType.CROSS_SIGNAL) return;
            }
            var edge = direction > 0 ? front.edge : graph.getConnectionsFrom(front.node2).get(front.node1);
            if (edge == null) return;
            recoveryEdge = edge;
            recoveryPosition = direction > 0 ? front.position : edge.getLength() - front.position;
            boolean continuing = previous != null && Objects.equals(previous.recoveryId, id)
                && previous.reached(edge, recoveryPosition);
            if (continuing && previous.recovered != null && previous.recovered.group == group
                && valid(previous.recovered) && !previous.recovered.signal.blockEntities.get(previous.recovered.side).isEmpty()) {
                recovered = previous.recovered;
            } else {
                var work = continuing && previous.search != null && previous.search.group == group
                    ? previous.search : new EntrySearch(edge, recoveryPosition, group);
                recovered = findEntry(work, id);
            }
            if (recovered == null) {
                if (id != null) uncertainEntry = true;
                return;
            }
            if (!recovered.cross) return;
            entered = recovered;
            chainStart = entered.signal.id;
            insideChain = cruise;
            reserveThroughExit = true;
            blocked = entered.signal.id;
            side = entered.side;
            chainEntry = 0;
        }

        private boolean reached(TrackEdge edge, double position) {
            if (edge == expectedEdge && Math.abs(position - expectedPosition) < 1e-6) return true;
            return edge == recoveryEdge && position >= recoveryPosition
                && (position == recoveryPosition || !edge.getEdgeData().hasSignalBoundaries());
        }

        // 只携带搜索数据，避免跨刻保留旧 Scan 和列车引用链。
        private static final class EntrySearch {
            final TrackEdge front;
            final double position;
            final SignalEdgeGroup group;
            final ArrayDeque<TrackEdge> queue = new ArrayDeque<>();
            final Set<TrackEdge> visited = new HashSet<>();
            Reservation result;
            boolean multipleOrdinary;
            boolean uncertain;

            EntrySearch(TrackEdge front, double position, SignalEdgeGroup group) {
                this.front = front;
                this.position = position;
                this.group = group;
                queue.add(front);
                visited.add(front);
            }

            void enqueueIncoming(TrackGraph graph, TrackEdge edge) {
                for (var node : graph.getConnectionsFrom(edge.node1).keySet()) {
                    if (node == edge.node2) continue;
                    var incoming = graph.getConnectionsFrom(node).get(edge.node1);
                    if (incoming != null && incoming.canTravelTo(edge) && visited.add(incoming)) {
                        queue.addLast(incoming);
                    }
                }
            }
        }

        public enum Lock { PENDING, LOCKED, CLEAR }

        // 生成时 Create 可能只记录车头所在区间，缺少入口 ID。沿合法来向找最近边界，
        // 任一来向可能已经越过链式入口时都保持原进路。
        public Lock rerouteLock(TravellingPoint front) {
            var current = front.edge.getEdgeData().getGroupAtPosition(graph, front.position);
            if (graph.id.equals(current)) return Lock.CLEAR;
            var group = Create.RAILWAYS.signalEdgeGroups.get(current);
            if (group == null || group.isOccupiedUnless(train)) return Lock.LOCKED;
            if (group.fallbackGroup) return Lock.CLEAR;
            var id = train.occupiedSignalBlocks.get(current);
            if (id != null) {
                var entry = graph.getPoint(EdgePointType.SIGNAL, id);
                if (entry == null) return Lock.LOCKED;
                boolean primary = current.equals(entry.groups.get(true));
                if (!current.equals(entry.groups.get(primary)) || current.equals(entry.groups.get(!primary))
                    || entry.types.get(primary) == SignalType.CROSS_SIGNAL)
                    return Lock.LOCKED;
                return Lock.CLEAR;
            }
            if (search == null) search = new EntrySearch(front.edge, front.position, group);
            if (search.group != group) return Lock.LOCKED;
            while (!search.queue.isEmpty()) {
                if (search.visited.size() > Performance.SEARCH_LIMIT.get()) return Lock.LOCKED;
                if (!components().signals.takeEdge(train)) return Lock.PENDING;
                var edge = search.queue.removeFirst();
                if (edge.isInterDimensional()) return Lock.LOCKED;
                boolean boundary = false;
                for (var point : edge.getEdgeData().getPoints().reversed()) {
                    if (!(point instanceof SignalBoundary signal)
                        || edge == front.edge && point.getLocationOn(edge) > front.position) continue;
                    if (!current.equals(signal.getGroup(edge.node2))
                        || signal.types.get(signal.isPrimary(edge.node2)) == SignalType.CROSS_SIGNAL) return Lock.LOCKED;
                    boundary = true;
                    break;
                }
                if (!boundary) search.enqueueIncoming(graph, edge);
            }
            return Lock.CLEAR;
        }

        private Reservation findEntry(EntrySearch work, UUID id) {
            var group = work.group;

            uncertainEntry = work.uncertain;
            while (!work.queue.isEmpty()) {
                if (work.visited.size() > Performance.SEARCH_LIMIT.get()) {
                    uncertainEntry = true;
                    return null;
                }
                if (!components().signals.takeEdge(train)) {
                    work.uncertain = uncertainEntry;
                    search = work;
                    uncertainEntry = true;
                    return null;
                }
                var edge = work.queue.removeFirst();
                if (edge.isInterDimensional()) {
                    if (id == null) uncertainEntry = true;
                    continue;
                }
                boolean boundary = false;
                for (var point : edge.getEdgeData().getPoints().reversed()) {
                    if (!(point instanceof SignalBoundary signal)
                        || edge == work.front && point.getLocationOn(edge) > work.position) continue;
                    boundary = true;
                    if (id != null && !id.equals(signal.id)) break;
                    boolean side = signal.isPrimary(edge.node2);
                    boolean cross = signal.types.get(side) == SignalType.CROSS_SIGNAL;
                    var entry = new Reservation(group, signal, side, cross, 0);
                    if (!valid(entry) || !signal.canNavigateVia(edge.node2)) {
                        uncertainEntry = true;
                        break;
                    }
                    if (id != null) return entry;
                    if (work.result != null && !work.result.equals(entry)) {
                        if (!work.result.cross && !entry.cross) {
                            work.multipleOrdinary = true;
                            break;
                        }
                        uncertainEntry = true;
                        return null;
                    }
                    work.result = entry;
                    break;
                }
                if (boundary) continue;
                work.enqueueIncoming(graph, edge);
            }
            if (work.result == null || !valid(work.result)
                || work.result.signal.blockEntities.get(work.result.side).isEmpty()) uncertainEntry = true;
            return uncertainEntry || work.multipleOrdinary ? null : work.result;
        }

        @Nullable
        public Map.Entry<TrackNode, TrackEdge> select(TravellingPoint point, boolean preview, double distance,
                Pair<Boolean, List<Map.Entry<TrackNode, TrackEdge>>> options) {
            if (search != null) return null;
            if (!approach.exits().isEmpty()) return approach.select(point.node2, options.getSecond());
            if (!cruise || !preview && (!pending() || atDestination)) return null;
            var chosen = point.steer(TravellingPoint.SteerDirection.NONE, UP).apply(graph, options);
            var incoming = direction > 0 ? point.edge : graph.getConnectionsFrom(point.node2).get(point.node1);
            if (incoming == null) return null;
            var branch = new Branch(incoming, chosen.getValue());
            if (preview) {
                for (int i = 0; i < confirmedJunctions; i++) {
                    if (junctions.get(i).equals(branch)) return chosen;
                }
                return null;
            }
            firstJunction = Math.min(firstJunction, distance);
            junctions.add(branch);
            return chosen;
        }

        public String obstructionDetail() {
            if (obstacle == null) return "passage=" + passage + " unknownJunction=" + unknownJunction();
            return "chainEntry=" + (pending() ? chainStart : null) + " signal=" + obstacle.id + " " + describeSection(obstacle.groups.get(obstacleSide))
                + " reason=" + (obstruction == null ? passage : obstruction);
        }

        public Passage passage() {
            return passage;
        }

        public boolean recoveringEntry() {
            return search != null;
        }

        public boolean pending() {
            return Double.isFinite(chainEntry);
        }

        public double stopBeforeObstruction() {
            // 入口已在车后时，可接近障碍物，但不能通过尚未确认的道岔。
            return insideChain ? Math.min(firstJunction, firstCrossing) : chainEntry;
        }

        public boolean unknownJunction() {
            return uncertainEntry && !atDestination;
        }

        public void noteCrossing(TravellingPoint scout, double distance, double step) {
            if (!insideChain) return;
            var toward = direction > 0 ? scout.node2 : scout.node1;
            double toNode = direction > 0 ? scout.edge.getLength() - scout.position : scout.position;
            if (toNode <= step && graph.getConnectionsFrom(toward).size() > 2) {
                firstJunction = Math.min(firstJunction, distance);
            }
            if (!scout.edge.getEdgeData().hasIntersections()) return;
            for (var crossing : scout.edge.getEdgeData().getIntersections()) {
                double ahead = direction * (crossing.location - scout.position);
                if (ahead >= 0 && ahead <= step) firstCrossing = Math.min(firstCrossing, distance);
            }
        }

        private void stopInsideChain(SignalBoundary signal, boolean primary, double distance) {
            blocked = signal.id;
            side = primary;
            double safe = Math.min(firstCrossing, firstJunction);
            if (safe <= distance) chainEntry = safe;
            else confirmSection();
        }

        public double entry() {
            return chainEntry;
        }

        public void confirmDestination() {
            atDestination = true;
            confirmSection();
        }

        public boolean atDestination() {
            return atDestination;
        }

        private void confirmSection() {
            confirmed = groups.size();
            confirmedJunctions = junctions.size();
            insideChain = false;
            reserveThroughExit = false;
            chainEntry = Double.POSITIVE_INFINITY;
        }

        private boolean sameRoute(Scan previous) {
            return previous != null && previous.graph == graph && previous.graphChecksum == graphChecksum
                && previous.revision == revision && previous.direction == direction && previous.cruise == cruise
                && previous.freeCruise == freeCruise && previous.chain == chain && previous.reserve == reserve
                && previous.approach.equals(approach);
        }

        private record Waypoint(TrackEdge edge, double start, double distance) {}

        // 仅保存拓扑和轨道点位置。每刻重新检查已走过的信号，禁止沿用旧的放行结果。
        private static final class ExitSearch {
            final Waypoint origin;
            final double range;
            final Set<TrackEdge> visited = new HashSet<>();
            final List<Waypoint> points = new ArrayList<>();
            final List<Branch> branches = new ArrayList<>();
            Waypoint cursor;
            String failure;
            boolean reachedDestination;
            boolean deferred;
            boolean terminalPoint;
            int reviewCost;
            boolean reviewDeferred;
            boolean reviewLimited;

            ExitSearch(Waypoint origin, double range) {
                this.origin = origin;
                this.range = range;
                cursor = origin;
            }
        }

        private boolean checkPoints(ServerLevel level, Waypoint step, StationStops stops, double range) {
            var edge = step.edge;
            for (var point : edge.getEdgeData().getPoints()) {
                double offset = point.getLocationOn(edge) - step.start;
                if (offset < 0) continue;
                if (offset > range) break;
                if (point instanceof GlobalStation station && stops != null && stops.willStop()
                    && !station.assembling && station.canApproachFrom(edge.node2)
                    && (direction > 0 || !StationBindings.get(level).bound(station))
                    && stops.accepts(edge.getPosition(graph, point.getLocationOn(edge) / edge.getLength()))) {
                    confirmDestination();
                    return true;
                }
                if (point instanceof SignalBoundary signal && (check(signal, edge.node2, step.distance + offset) || !pending()))
                    return true;
            }
            return false;
        }

        private void noExit(ExitSearch work, String reason) {
            if (work.failure == null) {
                work.failure = reason;
                TrainRuntime.debug().record("链式信号", "train=" + train.id + " graph=" + graph.id
                    + " entry=" + chainStart + " reason=" + reason + " edges=" + work.visited.size());
            }
            passage = Passage.INVALID;
        }

        public void findExit(ServerLevel level, TravellingPoint scout, double remaining, StationStops stops, double travelled) {
            var previous = components().signals.get(train);
            var edge = direction > 0 ? scout.edge : graph.getConnectionsFrom(scout.node2).get(scout.node1);
            if (edge == null) return;
            double start = direction > 0 ? scout.position : edge.getLength() - scout.position;
            var origin = new Waypoint(edge, start, travelled);
            var work = sameRoute(previous) && Objects.equals(previous.chainStart, chainStart) ? previous.exitSearch : null;
            if (work == null || !work.origin.equals(origin) || work.range != remaining) {
                work = new ExitSearch(origin, remaining);
            }
            exitSearch = work;
            int cost = work.reviewCost + work.branches.size();
            if (cost > Performance.REVIEW.get()) {
                if (!work.reviewLimited) {
                    work.reviewLimited = true;
                    TrainRuntime.debug().record("链式信号", "train=" + train.id + " entry=" + chainStart
                        + " reason=CHAIN_REVIEW_LIMIT cost=" + cost + " budget=" + Performance.REVIEW.get());
                }
                passage = Passage.INVALID;
                return;
            }
            if (!components().signals.review(train, cost)) {
                if (!work.reviewDeferred) {
                    work.reviewDeferred = true;
                    TrainRuntime.debug().record("链式信号", "train=" + train.id + " entry=" + chainStart
                        + " reason=CHAIN_REVIEW_PENDING cost=" + cost + " budget=" + Performance.REVIEW.get());
                }
                return;
            }
            distantBranches.addAll(work.branches);
            for (var step : work.points) {
                if (checkPoints(level, step, stops, remaining - (step.distance - travelled))) return;
            }
            if (work.terminalPoint) {
                // 本刻原出口已变成连锁入口，或原停靠站被跳过，从该边之后继续。
                work.terminalPoint = false;
                var terminal = work.cursor;
                double delta = terminal.edge.getLength() - terminal.start;
                if (remaining - (terminal.distance - travelled) <= delta) {
                    work.reachedDestination = true;
                } else {
                    int before = distantBranches.size();
                    var next = nextEdge(terminal.edge, true);
                    if (next == null) {
                        noExit(work, "CHAIN_NO_EXIT");
                        return;
                    }
                    if (distantBranches.size() > before) work.branches.add(distantBranches.getLast());
                    work.cursor = new Waypoint(next, 0, terminal.distance + delta);
                }
            }
            if (work.reachedDestination) {
                confirmDestination();
                return;
            }
            if (work.failure != null) {
                passage = Passage.INVALID;
                return;
            }
            while (components().signals.takeEdge(train)) {
                var step = work.cursor;
                edge = step.edge;
                if (work.visited.size() >= Performance.SEARCH_LIMIT.get()) {
                    noExit(work, "CHAIN_LIMIT");
                    return;
                }
                if (!work.visited.add(edge)) {
                    noExit(work, "CHAIN_LOOP");
                    return;
                }
                double length = edge.getLength();
                double delta = length - step.start;
                if (edge.isInterDimensional() || !(length > 0) || !Double.isFinite(delta) || delta < 0
                    || delta > 0 && step.distance + delta <= step.distance) {
                    noExit(work, "INVALID_EDGE");
                    return;
                }
                double range = remaining - (step.distance - travelled);
                if (edge.getEdgeData().hasPoints()) {
                    work.reviewCost += Math.max(1, edge.getEdgeData().getPoints().size());
                    work.points.add(step);
                    if (checkPoints(level, step, stops, range)) {
                        work.terminalPoint = true;
                        return;
                    }
                }
                if (range <= delta) {
                    work.reachedDestination = true;
                    confirmDestination();
                    return;
                }
                int before = distantBranches.size();
                var next = nextEdge(edge, true);
                if (next == null) {
                    noExit(work, "CHAIN_NO_EXIT");
                    return;
                }
                if (distantBranches.size() > before) work.branches.add(distantBranches.getLast());
                work.cursor = new Waypoint(next, 0, step.distance + delta);
            }
            // 预算耗尽时保留 pending，车头只能靠近尚未确认的入口。
            if (!work.deferred && train.speed == 0) {
                work.deferred = true;
                TrainRuntime.debug().record("链式信号", "train=" + train.id + " graph=" + graph.id
                    + " entry=" + chainStart + " reason=CHAIN_SEARCH_PENDING edges=" + work.visited.size());
            }
        }

        private TrackEdge nextEdge(TrackEdge edge, boolean record) {
            var connections = graph.getConnectionsFrom(edge.node2);
            // 倒车时 Create 用反向边检查可行性，但传给 steer 的仍是从道岔向外的边。
            boolean reverse = cruise && direction < 0;
            var incoming = reverse ? graph.getConnectionsFrom(edge.node2).get(edge.node1) : edge;
            if (incoming == null) return null;
            Map.Entry<TrackNode, TrackEdge> first = null;
            List<Map.Entry<TrackNode, TrackEdge>> options = null;
            for (var option : connections.entrySet()) {
                if (option.getKey() == edge.node1) continue;
                if (reverse) {
                    var back = graph.getConnectionsFrom(option.getKey()).get(edge.node2);
                    if (back == null || !back.canTravelTo(incoming)) continue;
                } else if (!edge.canTravelTo(option.getValue())) continue;
                if (first == null) {
                    first = option;
                    continue;
                }
                if (!cruise && approach.exits().isEmpty()) return null;
                if (options == null) {
                    options = new ArrayList<>();
                    options.add(first);
                }
                options.add(option);
            }
            if (options == null) {
                if (first == null || !approach.matches(edge.node2, first.getKey())) return null;
                return first.getValue();
            }
            if (!cruise) {
                var selected = approach.select(edge.node2, options);
                return selected == null ? null : selected.getValue();
            }
            var point = new TravellingPoint(incoming.node1, incoming.node2, incoming,
                reverse ? 0 : incoming.getLength(), false);
            var next = point.steer(TravellingPoint.SteerDirection.NONE, UP)
                .apply(graph, Pair.of(!reverse, options)).getValue();
            if (record) distantBranches.add(new Branch(edge, next));
            return next;
        }

        public boolean check(SignalBoundary signal, TrackNode toward, double distance) {
            boolean primary = signal.isPrimary(toward);
            if (!pending()) {
                blocked = signal.id;
                side = primary;
            }
            var group = Create.RAILWAYS.signalEdgeGroups.get(signal.getGroup(toward));
            if (!signal.canNavigateVia(toward) || group == null || group.id.equals(signal.groups.get(!primary))) {
                if (insideChain) stopInsideChain(signal, primary, distance);
                passage = Passage.INVALID;
                obstacle = signal;
                obstacleSide = primary;
                return true;
            }
            if (signal.isForcedRed(toward) || group.isOccupiedUnless(train)) {
                // 已越过入口后按实际红灯制动。视距外只停止预留，进入制动视距后再限速。
                if (insideChain) stopInsideChain(signal, primary, distance);
                passage = Passage.WAIT;
                obstruction = obstructionReason(signal, primary, group);
                obstacle = signal;
                obstacleSide = primary;
                return true;
            }
            boolean cross = chain && signal.types.get(primary) == SignalType.CROSS_SIGNAL;
            if (cross && insideChain) {
                // 下一道入口是新的制动点，但必须等到普通出口确认后才能预留后续区段。
                confirmedJunctions = junctions.size();
                insideChain = false;
                chainEntry = Math.min(distance, Math.min(firstCrossing, firstJunction));
                blocked = signal.id;
                side = primary;
            }
            if (cross && !pending()) chainStart = signal.id;
            // 连锁入口至普通出口共用同一入口距离，整条进路一起确认。
            if (reserve || freeCruise) {
                groups.add(new Reservation(group, signal, primary, cross,
                    reserveThroughExit ? 0 : Math.min(chainEntry, distance)));
            }
            if (cross) {
                chainEntry = Math.min(chainEntry, distance);
            } else {
                confirmSection();
            }
            return false;
        }

        private String obstructionReason(SignalBoundary signal, boolean primary, SignalEdgeGroup group) {
            if (signal.isForcedRed(primary)) return "signal.forced";
            if (group.reserved != null) return "section.reserved";
            boolean reserved = false;
            for (var other : group.trains) {
                if (other == train) continue;
                if (other.occupiedSignalBlocks.containsKey(group.id)) return "section.occupied";
                reserved = true;
            }
            return reserved ? "section.reserved" : "section.crossing";
        }

        public void finish(boolean stoppedAtSignal, double available) {
            var previous = components().signals.detach(train);
            stopped = stoppedAtSignal;
            if (stopped && blocked != null && passage == Passage.WAIT) {
                waitTicks = previous != null && previous.passage == Passage.WAIT
                    && blocked.equals(previous.blocked) && side == previous.side
                    && previous.obstacle == obstacle && previous.obstacleSide == obstacleSide
                    && Objects.equals(previous.obstruction, obstruction)
                    ? previous.waitTicks + 1 : 1;
            }
            // 预留首段和下一刻可能越过的其他入口，避免高速通过短区段时漏掉下一组。
            int keep = 0;
            while (keep < confirmed && (train.speed != 0 || cruise && entered != null && groups.get(keep).entry == 0)) {
                double entry = groups.get(keep).entry();
                if (entry >= available || entry > groups.getFirst().entry() && entry > Math.abs(train.speed)) break;
                keep++;
            }
            if (keep < groups.size()) groups.subList(keep, groups.size()).clear();
            if (!cruise && sameRoute(previous) && !previous.groups.isEmpty() && reserve && chain && previous.validReservations()) {
                retainChain(previous);
            }
            if (!groups.isEmpty() || stoppedAtSignal || freeCruise || exitSearch != null || search != null || recovered != null) {
                components().signals.register(train, this);
                publish();
            }
            if (stopped || previous != null && previous.stopped) TrainRuntime.changed(train, TrainChange.SIGNAL);
        }

        private void invalidate() {
            withdraw();
            groups.clear();
            invalidated = true;
        }

        private boolean validReservations() {
            if (train.graph != graph || chain != Signal.CHAIN.enabled() || reserve != Signal.RESERVE.enabled()) return false;
            if (groups.isEmpty() && confirmedJunctions == 0) return true;
            boolean changed = graph.getChecksum() != graphChecksum || ((TrackRevision) graph).skyrail$revision() != revision;
            if (changed && (!freeCruise || !routeStillConnected())) return false;
            if (entered != null && !valid(entered)) return false;
            if (cruise) {
                for (var branch : junctions) if (!validBranch(branch)) return false;
                for (var branch : distantBranches) if (!validBranch(branch)) return false;
            }
            for (var r : groups) {
                if (!valid(r) || r.signal.isForcedRed(r.side) || r.signal.blockEntities.get(r.side).isEmpty()
                    || r.group.isOccupiedUnless(train)) return false;
            }
            return true;
        }

        // 同一张图可能覆盖远处线路。仅在图变更时，沿原方向逐边核对已确认的信号序列。
        private boolean routeStillConnected() {
            if (groups.isEmpty()) return true;
            var front = CallJourney.front(train, direction);
            if (front.edge == null) return false;
            var edge = direction > 0 ? front.edge : graph.getConnectionsFrom(front.node2).get(front.node1);
            if (edge == null || graph.getConnectionsFrom(edge.node1).get(edge.node2) != edge) return false;
            double start = direction > 0 ? front.position : edge.getLength() - front.position;
            var visited = new HashSet<TrackEdge>();
            int index = 0;
            while (edge != null && !edge.isInterDimensional() && visited.size() < Performance.SEARCH_LIMIT.get() && visited.add(edge)) {
                for (var point : edge.getEdgeData().getPoints()) {
                    if (!(point instanceof SignalBoundary signal) || point.getLocationOn(edge) <= start) continue;
                    var expected = groups.get(index);
                    if (signal != expected.signal || signal.isPrimary(edge.node2) != expected.side) return false;
                    if (++index == groups.size()) return true;
                }
                start = -1;
                edge = nextEdge(edge, false);
            }
            return false;
        }

        private boolean canMove(TravellingPoint front, double distance, boolean forward) {
            if (front.edge == null || front.edge.isInterDimensional()) return false;
            if (graph.getConnectionsFrom(front.node1).get(front.node2) != front.edge) return false;
            var scout = new TravellingPoint(front.node1, front.node2, front.edge, front.position, front.upsideDown);
            // 本刻实际经过的信号和分支必须都在已确认的进路上，包括关闭预留时。
            boolean[] clear = {true};
            boolean[] crossed = {false};
            ProbeTravel.move(scout, graph, distance, (track, options) -> {
                var selected = forward ? select(scout, true, 0, options) : null;
                if (selected != null) return selected;
                clear[0] = false;
                return options.getSecond().getFirst();
            }, (offset, point) -> {
                if (!(point.getFirst() instanceof SignalBoundary signal)) return false;
                crossed[0] = true;
                boolean side = signal.isPrimary(point.getSecond().getSecond());
                if (forward) {
                    for (var r : groups) if (r.signal == signal && r.side == side) return false;
                }
                clear[0] = false;
                return true;
            }, scout.ignoreTurns(), portal -> {
                clear[0] = false;
                return true;
            });
            if (!clear[0] || scout.blocked) return false;
            if (forward && !crossed[0] && (recovered != null || search != null)) {
                expectedEdge = direction > 0 ? scout.edge : graph.getConnectionsFrom(scout.node2).get(scout.node1);
                expectedPosition = direction > 0 ? scout.position : scout.edge.getLength() - scout.position;
            }
            return true;
        }

        @SuppressWarnings("BooleanMethodIsAlwaysInverted")
        private boolean validBranch(Branch branch) {
            var edge = branch.incoming;
            return graph.getConnectionsFrom(edge.node1).get(edge.node2) == edge
                && nextEdge(edge, false) == branch.outgoing;
        }

        private boolean valid(Reservation r) {
            return Create.RAILWAYS.signalEdgeGroups.get(r.group.id) == r.group
                && graph.getPoint(EdgePointType.SIGNAL, r.signal.id) == r.signal
                && r.group.id.equals(r.signal.groups.get(r.side))
                && !r.group.id.equals(r.signal.groups.get(!r.side))
                && r.cross == (chain && r.signal.types.get(r.side) == SignalType.CROSS_SIGNAL);
        }

        // 车头通过连锁入口后，已进入的区段交给 Create，其余区段保留至普通出口。
        private void retainChain(Scan previous) {
            var front = CallJourney.front(train, direction);
            if (front.edge == null) return;
            var current = front.edge.getEdgeData().getGroupAtPosition(graph, front.position);
            int first = 0;
            var old = previous.groups;
            if (previous.entered != null && previous.entered.group.id.equals(current)) {
                entered = previous.entered;
            }
            for (int i = 0; i < old.size(); i++) {
                var r = old.get(i);
                if (r.group.id.equals(current) && r.signal.id.equals(train.occupiedSignalBlocks.get(current))) {
                    if (!r.cross) return;
                    entered = r;
                    first = i + 1;
                    break;
                }
            }
            if (entered == null || first == old.size()) return;
            int end = first;
            do {
                end++;
            } while (end < old.size() && old.get(end - 1).cross);
            var tail = old.subList(first, end);
            if (!groups.isEmpty()) {
                var retained = new HashSet<SignalBoundary>();
                for (var r : tail) retained.add(r.signal);
                groups.removeIf(next -> retained.contains(next.signal));
            }
            groups.addAll(0, tail);
        }

        private boolean holds(SignalEdgeGroup group) {
            for (var reservation : groups) if (reservation.group() == group) return true;
            return false;
        }

        private void publish() {
            if (!reserve) return;
            for (var reservation : groups) {
                var group = reservation.group();
                if (Create.RAILWAYS.signalEdgeGroups.get(group.id) == group) group.trains.add(train);
            }
        }

        public void withdraw() {
            if (!reserve) return;
            for (var reservation : groups) {
                var group = reservation.group();
                if (!train.occupiedSignalBlocks.containsKey(group.id) && !train.reservedSignalBlocks.contains(group.id)) {
                    group.trains.remove(train);
                }
            }
        }
    }
}
