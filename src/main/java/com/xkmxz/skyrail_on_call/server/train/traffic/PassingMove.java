package com.xkmxz.skyrail_on_call.server.train.traffic;

import com.simibubi.create.Create;
import com.simibubi.create.content.trains.entity.Train;
import com.simibubi.create.content.trains.graph.TrackEdge;
import com.xkmxz.skyrail_on_call.server.train.journey.CallJourney;
import com.xkmxz.skyrail_on_call.server.train.motion.ConstraintSource;
import com.xkmxz.skyrail_on_call.server.train.motion.MotionResolver;
import com.xkmxz.skyrail_on_call.server.train.navigation.NavigationTrips.Plan;
import com.xkmxz.skyrail_on_call.server.train.navigation.NavigationTrips;
import com.xkmxz.skyrail_on_call.server.train.navigation.RemoteTrackDestination;
import com.xkmxz.skyrail_on_call.server.train.navigation.Trip;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainActivity;
import com.xkmxz.skyrail_on_call.server.train.signal.SignalControl;
import java.util.Comparator;
import java.util.HashSet;
import java.util.PriorityQueue;

/** One temporary reverse leg. The trip keeps its original destination and arrival end. */
public final class PassingMove {
    private static final int SEARCH_DISTANCE = 512;
    private static final int MARGIN = 8;
    private final Train peer;
    private final RemoteTrackDestination through;
    public final Plan retreat;
    private boolean parked;
    private long nextCheck;

    private PassingMove(Train peer, RemoteTrackDestination through, Plan retreat) {
        this.peer = peer;
        this.through = through;
        this.retreat = retreat;
    }

    @SuppressWarnings("BooleanMethodIsAlwaysInverted")
    private static boolean eligible(Train train, Trip trip, Train peer) {
        return trip != null && trip.plan() != null && !trip.isPassing() && !NavigationTrips.heldForPassing(train)
            && !train.invalid && !train.derailed && !train.carriages.isEmpty() && !TrainActivity.hasDriver(train)
            && train.navigation.destination == trip.plan().destination()
            && (train.navigation.waitingForSignal == null || SignalControl.blockers(train).containsKey(peer))
            && trip.plan().destination().isOn(train.graph) && Math.abs(train.speed) <= 0.01;
    }

    static boolean begin(Train train, Train peer) {
        var trip = NavigationTrips.activeTrip(train);
        var other = NavigationTrips.activeTrip(peer);
        if (!eligible(train, trip, peer) || !eligible(peer, other, train) || train.graph != peer.graph) return false;
        int direction = train.navigation.destinationBehindTrain ? -1 : 1;
        int oncoming = peer.navigation.destinationBehindTrain ? -1 : 1;
        var front = CallJourney.front(train, direction);
        var opposite = CallJourney.front(peer, oncoming);
        if (front.edge == null || opposite.edge == null) return false;
        var heading = front.edge.getDirectionAt(front.position).scale(direction);
        var theirs = opposite.edge.getDirectionAt(opposite.position).scale(oncoming);
        if (heading.dot(theirs) > -0.75 || !RailTraffic.onRoute(peer, front.getPosition(train.graph))
            || !RailTraffic.onRoute(train, opposite.getPosition(train.graph))) return false;
        var retreat = siding(train, peer, -direction);
        if (retreat == null) return false;
        if (retreat.destination().startAutomatic(train, retreat.path()) < 0) return false;
        trip.plan().destination().cancelReservation(train);
        trip.beginPassing(new PassingMove(peer, other.plan().destination(), retreat));
        MotionResolver.stop(train, ConstraintSource.PASSING);
        RailTraffic.register(train, retreat);
        Create.RAILWAYS.markTracksDirty();
        return true;
    }

    private record Step(TrackEdge edge, double distance, double offset, boolean branched, double free) {}

    private static Plan siding(Train train, Train peer, int direction) {
        var rear = CallJourney.front(train, direction);
        var graph = train.graph;
        if (rear.edge == null || rear.node2 == null) return null;
        var first = direction > 0 ? rear.edge : graph.getConnectionsFrom(rear.node2).get(rear.node1);
        if (first == null) return null;
        double offset = direction > 0 ? rear.position : first.getLength() - rear.position;
        var queue = new PriorityQueue<>(Comparator.comparingDouble(Step::distance)
            .thenComparingInt(step -> step.edge.node1.getNetId())
            .thenComparingInt(step -> step.edge.node2.getNetId())
            .thenComparing(Comparator.comparingDouble(Step::free).reversed()));
        var visited = new HashSet<TrackEdge>();
        queue.add(new Step(first, 0, offset, false, 0));
        double required = RailTraffic.span(train) + MARGIN + 2;
        int probes = 0;
        while (!queue.isEmpty() && visited.size() < 256) {
            var step = queue.remove();
            var edge = step.edge;
            if (!visited.add(edge) || edge.isInterDimensional() || edge.getLength() <= 0) continue;
            var reverse = graph.getConnectionsFrom(edge.node2).get(edge.node1);
            if (reverse == null || reverse.getEdgeData().getPoints().stream()
                .anyMatch(point -> !point.canNavigateVia(reverse.node2))) continue;
            double free = step.free;
            double length = edge.getLength();
            double limit = Math.min(length, SEARCH_DISTANCE - step.distance + step.offset);
            if (step.branched) {
                for (double at = step.offset; at < limit; at += 1) {
                    var point = edge.getPosition(graph, at / length);
                    free = RailTraffic.onRoute(peer, point) ? 0 : free + 1;
                    if (free < required || at < 1 || length - at < 1) continue;
                    if (++probes > 12) return null;
                    var stop = new RemoteTrackDestination(graph, edge, reverse, at / length);
                    var plan = NavigationTrips.planFromEnd(train, stop, stop, direction > 0, direction);
                    if (plan != null && Math.abs(plan.path().distance) <= SEARCH_DISTANCE
                        && RailTraffic.clearForRetreat(train, peer, plan)) return plan;
                    free = 0;
                }
            }
            double distance = step.distance + length - step.offset;
            if (distance >= SEARCH_DISTANCE) continue;
            var options = graph.getConnectionsFrom(edge.node2).values().stream()
                .filter(next -> next.node2 != edge.node1 && !next.isInterDimensional() && edge.canTravelTo(next))
                .toList();
            boolean split = options.size() > 1 && RailTraffic.onRoute(peer, edge.getPosition(graph, 1));
            for (var next : options) {
                queue.add(new Step(next, distance, 0, step.branched || split, split ? 0 : free));
            }
        }
        return null;
    }

    public boolean holds(Train train) {
        return !parked && peer == train && train.navigation.destination == through;
    }

    public boolean parked() {
        return parked;
    }

    public void park(Train train) {
        MotionResolver.park(train, ConstraintSource.PASSING);
        parked = true;
    }

    public void tick(Train train, Trip trip, long now) {
        if (!parked || now < nextCheck) return;
        nextCheck = now + 20;
        var original = trip.plan();
        var resume = NavigationTrips.planFromEnd(train, original.station(), original.destination(),
            retreat.path().distance < 0, original.arrivalEnd());
        if (resume == null || resume.geometry().length == 0 || !RailTraffic.clearedForReturn(train, peer, resume)) return;
        if (resume.destination().startAutomatic(train, resume.path()) < 0) return;
        trip.resume(resume);
        RailTraffic.register(train, resume);
        Create.RAILWAYS.markTracksDirty();
    }
}
