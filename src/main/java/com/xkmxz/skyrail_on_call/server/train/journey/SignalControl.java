package com.xkmxz.skyrail_on_call.server.train.journey;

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
import com.xkmxz.skyrail_on_call.mixin.create.NavigationAccess;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import javax.annotation.Nullable;
import net.createmod.catnip.data.Couple;
import net.createmod.catnip.data.Pair;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;

public final class SignalControl {
    private SignalControl() {}

    // 巡航只参与 Create 每刻重建的占用表，避免写入原生导航的存档预留。
    private static final Map<Train, Scan> ACTIVE = new HashMap<>();

    public static void cancelNavigation(Train train) {
        var navigation = train.navigation;
        navigation.cancelNavigation();
        navigation.waitingForSignal = null;
        navigation.ticksWaitingForSignal = 0;
        navigation.distanceToSignal = Double.MAX_VALUE;
        ((NavigationAccess) navigation).skyrail$waitingGroups().clear();
        release(train);
    }

    private static boolean nativeWait(Train train) {
        var nav = train.navigation;
        return nav.destination != null && nav.waitingForSignal != null && nav.waitingForSignal.getFirst() != null;
    }

    public static boolean waiting(Train train) {
        var scan = ACTIVE.get(train);
        return nativeWait(train) || scan != null && scan.waitTicks > 0;
    }

    public static boolean waitingAt(Train train, UUID boundary, boolean side) {
        if (nativeWait(train)) {
            var wait = train.navigation.waitingForSignal;
            return boundary.equals(wait.getFirst()) && side == wait.getSecond();
        }
        var scan = ACTIVE.get(train);
        return scan != null && scan.waitTicks > 0 && boundary.equals(scan.blocked) && side == scan.side;
    }

    @Nullable
    public static Component waitReason(Train train) {
        var scan = ACTIVE.get(train);
        if (scan == null || !scan.cruise || scan.waitTicks == 0 || nativeWait(train)) return null;
        String reason = switch (scan.passage) {
            case INVALID -> "invalid";
            case CLEAR -> "unknown_route";
            case WAIT -> scan.obstacle.isForcedRed(scan.obstacleSide) ? "forced" : "blocked";
        };
        var message = Component.translatable("skyrail_on_call.display.signal." + reason);
        var entry = scan.graph.getPoint(EdgePointType.SIGNAL, scan.blocked);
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
        var scan = ACTIVE.get(train);
        return scan == null ? 0 : scan.waitTicks;
    }

    static boolean stoppedAtSignal(Train train) {
        if (!waiting(train) || Math.abs(train.speed) >= 0.001 || NavigationTrips.heldForPassing(train)) return false;
        // Create 会预瞄远处的红灯，也会在站台内直接等候出站许可。
        return !nativeWait(train) || train.navigation.distanceToSignal <= 0.25
            || train.currentStation != null && train.navigation.ticksWaitingForSignal > 0 && !RailTraffic.waiting(train);
    }

    static boolean pauseTimeout(Train train) {
        return Signal.WAIT.enabled() && stoppedAtSignal(train);
    }

    static boolean deferPassing(Train train) {
        return Signal.PASSING.enabled() && waiting(train);
    }

    // 保存实际阻塞的进路区段，交叉占用可能对应多辆车。
    static Map<Train, Set<UUID>> blockers(Train train) {
        if (!deferPassing(train) || train.graph == null || !stoppedAtSignal(train)) return Map.of();
        var result = new HashMap<Train, Set<UUID>>();
        if (!nativeWait(train)) {
            var scan = ACTIVE.get(train);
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
        var scan = ACTIVE.get(train);
        return train.reservedSignalBlocks.contains(group.id) || scan != null && scan.holds(group);
    }

    public static void earlyTick(Train train) {
        var scan = ACTIVE.get(train);
        if (scan == null) return;
        if (train.graph != scan.graph || train.invalid || train.derailed
            || scan.cruise && train.speed * scan.direction < 0
            || train.navigation.destination != null && (scan.cruise || !(train.navigation.destination instanceof RemoteTrackDestination))
            || scan.chain != Signal.CHAIN.enabled() || !scan.validReservations()) {
            release(train);
            return;
        }
        scan.publish();
    }

    public static void release(Train train) {
        var scan = ACTIVE.remove(train);
        if (scan != null) scan.withdraw();
    }

    static void finishTick() {
        ACTIVE.values().removeIf(scan -> {
            if (scan.refreshed) {
                scan.refreshed = false;
                return false;
            }
            scan.withdraw();
            return true;
        });
    }

    static void reset() {
        ACTIVE.values().forEach(Scan::withdraw);
        ACTIVE.clear();
    }

    static boolean blocked(SignalBoundary signal, TrackNode toward, Train train) {
        var group = Create.RAILWAYS.signalEdgeGroups.get(signal.getGroup(toward));
        return !signal.canNavigateVia(toward) || signal.isForcedRed(toward)
            || group == null || group.isOccupiedUnless(train);
    }

    public enum Passage { CLEAR, WAIT, INVALID }

    public static Passage spawnSection(TrackGraph graph, TravellingPoint rear) {
        var id = rear.edge.getEdgeData().getGroupAtPosition(graph, rear.position);
        if (graph.id.equals(id)) return Passage.CLEAR;
        var group = Create.RAILWAYS.signalEdgeGroups.get(id);
        if (group == null) return Passage.INVALID;
        return group.fallbackGroup || !group.isOccupiedUnless((Train) null) ? Passage.CLEAR : Passage.WAIT;
    }

    static final class Scan {
        private static final Vec3 UP = new Vec3(0, 1, 0);
        private final boolean cruise;
        private boolean insideChain;
        private record Branch(TrackEdge incoming, TrackEdge outgoing) {}
        private final List<Branch> junctions = new ArrayList<>();
        private final List<Branch> distantBranches = new ArrayList<>();
        private double firstJunction = Double.POSITIVE_INFINITY;
        private Map<TrackEdge, TrackEdge> corridor;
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
        private boolean obstacleSide;
        private int waitTicks;
        private int confirmed;
        private boolean atDestination;
        private Reservation entered;
        private UUID chainStart;
        private double chainEntry = Double.POSITIVE_INFINITY;

        Scan(Train train, TrackGraph graph, int direction, boolean cruise) {
            this.train = train;
            this.graph = graph;
            this.cruise = cruise && chain && train != null && train.navigation.destination == null;
            graphChecksum = graph.getChecksum();
            this.direction = direction;
            reserve = train != null && Signal.RESERVE.enabled();
            var previous = ACTIVE.get(train);
            boolean recover = reserve && chain && (previous == null || previous.groups.isEmpty());
            if (this.cruise) {
                if (previous != null && previous.cruise && previous.graph == graph
                    && previous.graphChecksum == graphChecksum && previous.direction == direction) {
                    corridor = previous.corridor;
                } else {
                    previous = null;
                }
                recoverCruiseEntry(previous);
            } else if (recover) recoverEnteredChain();
        }

        // 占用表重建后入口 UUID 可能为空。只接受车头后方最近、方向正确且能唯一确认的入口。
        private void recoverCruiseEntry(Scan previous) {
            if (train.occupiedSignalBlocks.isEmpty()) return;
            var front = CallJourney.front(train, direction);
            if (front.edge == null || front.edge.isInterDimensional()) return;
            var current = front.edge.getEdgeData().getGroupAtPosition(graph, front.position);
            if (current == null || !train.occupiedSignalBlocks.containsKey(current)) return;
            var group = Create.RAILWAYS.signalEdgeGroups.get(current);
            if (group == null || group.fallbackGroup) return;
            var id = train.occupiedSignalBlocks.get(current);
            if (id != null) {
                var signal = graph.getPoint(EdgePointType.SIGNAL, id);
                if (signal == null || signal.types.get(current.equals(signal.groups.get(true))) != SignalType.CROSS_SIGNAL) return;
            }
            var edge = direction > 0 ? front.edge : graph.getConnectionsFrom(front.node2).get(front.node1);
            if (edge == null) return;
            recoveryEdge = edge;
            recoveryPosition = direction > 0 ? front.position : edge.getLength() - front.position;
            if (previous != null && previous.recoveryEdge == edge && previous.entered != null
                && previous.recoveryPosition <= recoveryPosition && previous.entered.group == group
                && id != null && previous.entered.signal.id.equals(id) && valid(previous.entered)
                && !previous.entered.signal.blockEntities.get(previous.entered.side).isEmpty()
                && !edge.getEdgeData().hasSignalBoundaries()) {
                entered = previous.entered;
            } else {
                entered = findEntry(edge, recoveryPosition, group, id);
            }
            if (entered == null) return;
            insideChain = true;
            reserveThroughExit = true;
            blocked = entered.signal.id;
            side = entered.side;
            chainEntry = 0;
        }

        private Reservation findEntry(TrackEdge front, double position, SignalEdgeGroup group, UUID id) {
            var queue = new ArrayDeque<TrackEdge>();
            var visited = new HashSet<TrackEdge>();
            queue.add(front);
            Reservation result = null;
            while (!queue.isEmpty()) {
                var edge = queue.removeFirst();
                if (!visited.add(edge) || edge.isInterDimensional() || visited.size() > 4096) return null;
                boolean boundary = false;
                for (var point : edge.getEdgeData().getPoints().reversed()) {
                    if (!(point instanceof SignalBoundary signal) || edge == front && point.getLocationOn(edge) > position) continue;
                    boundary = true;
                    if (id != null && !id.equals(signal.id)) break;
                    var entry = new Reservation(group, signal, signal.isPrimary(edge.node2), true, 0);
                    if (!valid(entry) || !signal.canNavigateVia(edge.node2)) return null;
                    if (id != null) return entry;
                    if (result != null) return null;
                    result = entry;
                    break;
                }
                if (boundary) continue;
                int before = queue.size();
                for (var node : graph.getConnectionsFrom(edge.node1).keySet()) {
                    if (node == edge.node2) continue;
                    var incoming = graph.getConnectionsFrom(node).get(edge.node1);
                    if (incoming != null && incoming.canTravelTo(edge)) queue.addLast(incoming);
                }
                if (id == null && before == queue.size()) return null;
            }
            return result;
        }

        @Nullable
        Map.Entry<TrackNode, TrackEdge> select(TravellingPoint point, boolean preview, double distance,
                Pair<Boolean, List<Map.Entry<TrackNode, TrackEdge>>> options) {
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

        private void recoverEnteredChain() {
            if (train.occupiedSignalBlocks.isEmpty()) return;
            var front = CallJourney.front(train, direction);
            if (front.edge == null) return;
            TrackEdge edge = direction > 0 ? front.edge
                : graph.getConnection(Couple.create(front.node2, front.node1));
            if (edge == null || edge.isInterDimensional()) return;
            double start = edge == front.edge ? front.position : edge.getLength() - front.position;
            double travelled = 0;
            var visited = new HashSet<TrackEdge>();
            while (edge != null && !edge.isInterDimensional() && visited.add(edge) && travelled < 16384) {
                var points = edge.getEdgeData().getPoints();
                for (int i = points.size() - 1; i >= 0; i--) {
                    var point = points.get(i);
                    if (!(point instanceof SignalBoundary signal)) continue;
                    double at = point.getLocationOn(edge);
                    if (at > start) continue;
                    boolean side = signal.isPrimary(edge.node2);
                    UUID groupId = signal.groups.get(side);
                    if (signal.types.get(side) != SignalType.CROSS_SIGNAL || groupId == null
                        || !signal.id.equals(train.occupiedSignalBlocks.get(groupId))) continue;
                    var group = Create.RAILWAYS.signalEdgeGroups.get(groupId);
                    if (group == null || !valid(new Reservation(group, signal, side, true, 0))) continue;
                    entered = new Reservation(group, signal, side, true, 0);
                    blocked = signal.id;
                    this.side = side;
                    chainStart = signal.id;
                    chainEntry = 0;
                    return;
                }
                travelled += start;
                var current = edge;
                var previous = graph.getConnectionsFrom(current.node1).values().stream()
                    .filter(candidate -> candidate.node2 != current.node2 && current.canTravelTo(candidate))
                    .toList();
                if (previous.size() != 1) return;
                edge = previous.getFirst();
                start = edge.getLength();
            }
        }

        Passage passage() {
            return passage;
        }

        boolean pending() {
            return Double.isFinite(chainEntry);
        }

        double stopBeforeObstruction() {
            // 入口已在车后时，可接近障碍物，但不能通过尚未确认的道岔。
            return insideChain ? firstJunction : chainEntry;
        }

        double entry() {
            return chainEntry;
        }

        void confirmDestination() {
            atDestination = true;
            confirmSection();
        }

        boolean atDestination() {
            return atDestination;
        }

        private void confirmSection() {
            confirmed = groups.size();
            confirmedJunctions = junctions.size();
            insideChain = false;
            reserveThroughExit = false;
            chainEntry = Double.POSITIVE_INFINITY;
        }

        // 巡航沿实车的默认转向查找出口，不能用旁路的绿灯放行。
        void findExit(TravellingPoint scout, double remaining, StationStops stops, double travelled) {
            var previous = ACTIVE.get(train);
            if (!cruise && previous != null && previous != this && chainStart != null
                && chainStart.equals(previous.chainStart) && previous.validReservations()
                && previous.groups.stream().anyMatch(Reservation::cross)) {
                var known = new HashSet<UUID>();
                for (var reservation : groups) known.add(reservation.signal.id);
                int first = 0;
                while (first < previous.groups.size()
                    && !chainStart.equals(previous.groups.get(first).signal.id)) first++;
                if (first == previous.groups.size()) return;
                int end = first;
                do {
                    end++;
                } while (end < previous.groups.size() && previous.groups.get(end - 1).cross);
                for (var reservation : previous.groups.subList(first, end)) {
                    if (known.add(reservation.signal.id)) {
                        groups.add(new Reservation(reservation.group, reservation.signal, reservation.side,
                            reservation.cross, chainEntry));
                    }
                }
                confirmDestination();
                return;
            }
            var edge = direction > 0 ? scout.edge : graph.getConnectionsFrom(scout.node2).get(scout.node1);
            if (edge == null) return;
            double start = direction > 0 ? scout.position : edge.getLength() - scout.position;
            var visited = new HashSet<TrackEdge>();
            while (edge != null && !edge.isInterDimensional() && visited.add(edge)) {
                for (var point : edge.getEdgeData().getPoints()) {
                    double offset = point.getLocationOn(edge) - start;
                    if (offset < 0) continue;
                    if (offset > remaining) break;
                    if (point instanceof GlobalStation station && stops != null && stops.willStop()
                        && !station.assembling && station.canApproachFrom(edge.node2)
                        && stops.accepts(edge.getPosition(graph, point.getLocationOn(edge) / edge.getLength()))) {
                        confirmDestination();
                        return;
                    }
                    if (point instanceof SignalBoundary signal && (check(signal, edge.node2, travelled + offset) || !pending())) return;
                }
                travelled += edge.getLength() - start;
                remaining -= edge.getLength() - start;
                if (remaining <= 0) {
                    confirmDestination();
                    return;
                }
                start = 0;
                edge = nextEdge(edge, true);
            }
        }

        private TrackEdge nextEdge(TrackEdge edge, boolean record) {
            var connections = graph.getConnectionsFrom(edge.node2);
            // 仅复用无分岔的有向连接。信号、站台、红石和占用仍逐刻读取。
            if (record && corridor != null && connections.size() == 2 && connections.get(edge.node1) != null) {
                var next = corridor.get(edge);
                if (next != null && connections.get(next.node2) == next) {
                    if (direction > 0) return next;
                    var back = graph.getConnectionsFrom(next.node2).get(edge.node2);
                    if (back != null && back.canTravelTo(connections.get(edge.node1))) return next;
                }
            }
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
                if (!cruise) return null;
                if (options == null) {
                    options = new ArrayList<>();
                    options.add(first);
                }
                options.add(option);
            }
            if (options == null) {
                if (first == null) return null;
                if (record && cruise && connections.size() == 2) {
                    if (corridor == null) corridor = new HashMap<>();
                    if (corridor.size() >= 4096) corridor.clear();
                    corridor.put(edge, first.getValue());
                }
                return first.getValue();
            }
            var point = new TravellingPoint(incoming.node1, incoming.node2, incoming,
                reverse ? 0 : incoming.getLength(), false);
            var next = point.steer(TravellingPoint.SteerDirection.NONE, UP)
                .apply(graph, Pair.of(!reverse, options)).getValue();
            if (record) distantBranches.add(new Branch(edge, next));
            return next;
        }

        boolean check(SignalBoundary signal, TrackNode toward, double distance) {
            boolean primary = signal.isPrimary(toward);
            if (!pending()) {
                blocked = signal.id;
                side = primary;
            }
            var group = Create.RAILWAYS.signalEdgeGroups.get(signal.getGroup(toward));
            if (!signal.canNavigateVia(toward) || group == null || group.id.equals(signal.groups.get(!primary))) {
                passage = Passage.INVALID;
                obstacle = signal;
                obstacleSide = primary;
                return true;
            }
            if (signal.isForcedRed(toward) || group.isOccupiedUnless(train)) {
                // 已越过入口后按实际红灯制动。视距外只停止预留，进入制动视距后再限速。
                if (insideChain) {
                    blocked = signal.id;
                    side = primary;
                    confirmSection();
                }
                passage = Passage.WAIT;
                obstacle = signal;
                obstacleSide = primary;
                return true;
            }
            boolean cross = chain && signal.types.get(primary) == SignalType.CROSS_SIGNAL;
            if (cross && insideChain) {
                // 下一道入口是新的制动点，但必须等到普通出口确认后才能预留后续区段。
                confirmedJunctions = junctions.size();
                insideChain = false;
                chainEntry = distance;
                blocked = signal.id;
                side = primary;
            }
            if (cross && !pending()) chainStart = signal.id;
            // 连锁入口至普通出口共用同一入口距离，整条进路一起确认。
            if (reserve) {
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

        void finish(boolean stoppedAtSignal, double available) {
            var previous = ACTIVE.remove(train);
            if (previous != null) previous.withdraw();
            if (stoppedAtSignal && blocked != null) {
                waitTicks = previous != null && blocked.equals(previous.blocked) && side == previous.side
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
            if (!cruise && previous != null && !previous.groups.isEmpty() && reserve && chain && previous.direction == direction
                && previous.graph == graph && previous.validReservations()) {
                retainChain(previous);
            }
            if (!groups.isEmpty() || stoppedAtSignal || cruise && (entered != null || corridor != null && chainStart != null)) {
                ACTIVE.put(train, this);
                publish();
            }
        }

        private boolean validReservations() {
            if (graph.getChecksum() != graphChecksum) return false;
            if (groups.isEmpty()) return true;
            if (!Signal.RESERVE.enabled() || entered != null && !valid(entered)) return false;
            if (cruise) {
                for (var branch : junctions) if (!validBranch(branch)) return false;
                for (var branch : distantBranches) if (!validBranch(branch)) return false;
            }
            for (var r : groups) if (!valid(r) || cruise && (r.signal.isForcedRed(r.side)
                || r.signal.blockEntities.get(r.side).isEmpty())) return false;
            return true;
        }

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
            for (var reservation : groups) {
                var group = reservation.group();
                if (Create.RAILWAYS.signalEdgeGroups.get(group.id) == group) group.trains.add(train);
            }
        }

        private void withdraw() {
            for (var reservation : groups) {
                var group = reservation.group();
                if (!train.occupiedSignalBlocks.containsKey(group.id) && !train.reservedSignalBlocks.contains(group.id)) {
                    group.trains.remove(train);
                }
            }
        }
    }
}
