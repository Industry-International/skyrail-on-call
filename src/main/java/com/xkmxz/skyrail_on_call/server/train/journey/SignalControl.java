package com.xkmxz.skyrail_on_call.server.train.journey;

import com.simibubi.create.Create;
import com.simibubi.create.content.trains.entity.Train;
import com.simibubi.create.content.trains.entity.TravellingPoint;
import com.simibubi.create.content.trains.graph.TrackGraph;
import com.simibubi.create.content.trains.graph.TrackNode;
import com.simibubi.create.content.trains.signal.SignalBlock.SignalType;
import com.simibubi.create.content.trains.signal.SignalBoundary;
import com.simibubi.create.content.trains.signal.SignalEdgeGroup;
import com.xkmxz.skyrail_on_call.config.Config.Signal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class SignalControl {
    private SignalControl() {}

    // 巡航只参与 Create 每刻重建的占用表，避免写入原生导航的存档预留。
    private static final Map<Train, Scan> ACTIVE = new HashMap<>();

    public static boolean waiting(Train train) {
        var scan = ACTIVE.get(train);
        return train.navigation.waitingForSignal != null || scan != null && scan.waitTicks > 0;
    }

    public static boolean waitingAt(Train train, UUID boundary, boolean side) {
        var nativeWait = train.navigation.waitingForSignal;
        if (nativeWait != null) return boundary.equals(nativeWait.getFirst()) && side == nativeWait.getSecond();
        var scan = ACTIVE.get(train);
        return scan != null && scan.waitTicks > 0 && boundary.equals(scan.blocked) && side == scan.side;
    }

    public static int waitTicks(Train train) {
        if (train.navigation.waitingForSignal != null) return train.navigation.ticksWaitingForSignal;
        var scan = ACTIVE.get(train);
        return scan == null ? 0 : scan.waitTicks;
    }

    static boolean pauseTimeout(Train train) {
        return Signal.WAIT.enabled() && waiting(train) && Math.abs(train.speed) < 0.001;
    }

    static boolean deferPassing(Train train) {
        return Signal.PASSING.enabled() && waiting(train);
    }

    public static boolean reserved(Train train, SignalEdgeGroup group) {
        var scan = ACTIVE.get(train);
        return train.reservedSignalBlocks.contains(group.id) || scan != null && scan.holds(group);
    }

    public static void earlyTick(Train train) {
        var scan = ACTIVE.get(train);
        if (scan == null) return;
        if (train.graph != scan.graph || train.invalid || train.derailed || train.navigation.destination != null
            || !Signal.RESERVE.enabled() && !scan.groups.isEmpty()) {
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

    public static boolean canSpawn(TrackGraph graph, TravellingPoint rear) {
        var id = rear.edge.getEdgeData().getGroupAtPosition(graph, rear.position);
        if (graph.id.equals(id)) return true;
        var group = Create.RAILWAYS.signalEdgeGroups.get(id);
        return group != null && (group.fallbackGroup || !group.isOccupiedUnless((Train) null));
    }

    static final class Scan {
        private final Train train;
        private final TrackGraph graph;
        private record Reservation(SignalEdgeGroup group, double entry) {}
        private final List<Reservation> groups = new ArrayList<>();
        private final boolean reserve = Signal.RESERVE.enabled();
        private final boolean chain = Signal.CHAIN.enabled();
        private boolean refreshed = true;
        private UUID blocked;
        private boolean side;
        private int waitTicks;
        private int confirmed;
        private double chainEntry = Double.POSITIVE_INFINITY;

        Scan(Train train) {
            this.train = train;
            graph = train.graph;
        }

        boolean pending() {
            return Double.isFinite(chainEntry);
        }

        double entry() {
            return chainEntry;
        }

        void findExit(TravellingPoint scout, double distance) {
            if (distance == 0) return;
            // 分岔处不能替驾驶员选路，保留未决入口，等到可确认出口才放行。
            boolean[] junction = {false};
            scout.travel(graph, distance, (trackGraph, options) -> {
                junction[0] = true;
                return options.getSecond().getFirst();
            }, (offset, point) -> {
                if (junction[0]) return true;
                if (!(point.getFirst() instanceof SignalBoundary signal)) return false;
                return check(signal, point.getSecond().getSecond(), chainEntry) || !pending();
            }, scout.ignoreTurns(), portal -> true);
        }

        boolean check(SignalBoundary signal, TrackNode toward, double distance) {
            boolean primary = signal.isPrimary(toward);
            if (!pending()) {
                blocked = signal.id;
                side = primary;
            }
            if (blocked(signal, toward, train)) return true;
            // 连锁入口至普通出口共用同一入口距离，整条进路一起确认。
            if (reserve) {
                var group = Create.RAILWAYS.signalEdgeGroups.get(signal.getGroup(toward));
                groups.add(new Reservation(group, Math.min(chainEntry, distance)));
            }
            if (chain && signal.types.get(primary) == SignalType.CROSS_SIGNAL) {
                chainEntry = Math.min(chainEntry, distance);
            } else {
                confirmed = groups.size();
                chainEntry = Double.POSITIVE_INFINITY;
            }
            return false;
        }

        void finish(boolean stoppedAtSignal, double available) {
            var previous = ACTIVE.remove(train);
            if (previous != null) previous.withdraw();
            if (stoppedAtSignal) {
                waitTicks = previous != null && blocked.equals(previous.blocked) && side == previous.side
                    ? previous.waitTicks + 1 : 1;
            }
            // 预留首段和下一刻可能越过的其他入口，避免高速通过短区段时漏掉下一组。
            int keep = 0;
            while (keep < confirmed && train.speed != 0) {
                double entry = groups.get(keep).entry();
                if (entry >= available || entry > groups.getFirst().entry() && entry > Math.abs(train.speed)) break;
                keep++;
            }
            if (keep < groups.size()) groups.subList(keep, groups.size()).clear();
            if (!groups.isEmpty() || stoppedAtSignal) {
                ACTIVE.put(train, this);
                publish();
            }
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
