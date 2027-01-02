package com.xkmxz.skyrail_on_call.server.train.navigation;

import com.simibubi.create.Create;
import com.simibubi.create.content.trains.entity.Train;
import com.simibubi.create.content.trains.graph.TrackEdge;
import com.simibubi.create.content.trains.graph.TrackGraph;
import com.simibubi.create.content.trains.graph.TrackNode;
import com.xkmxz.skyrail_on_call.server.train.claim.TrainClaims;
import com.xkmxz.skyrail_on_call.server.train.driving.DriverCruise;
import com.xkmxz.skyrail_on_call.server.train.journey.CallJourney;
import com.xkmxz.skyrail_on_call.server.train.lifecycle.TemporaryTrains;
import com.xkmxz.skyrail_on_call.server.train.motion.ConstraintSource;
import com.xkmxz.skyrail_on_call.server.train.motion.MotionResolver;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainActivity;
import com.xkmxz.skyrail_on_call.server.train.signal.SignalControl;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

public final class RegistryTrainControls {
    private static final double POSITION_EPSILON = 0.001;
    private static final double ALREADY_THERE = 0.05;

    public static Component call(ServerPlayer player, Train train) {
        if (train.graph == null || train.derailed || train.carriages.isEmpty()) {
            return TrainClaims.message("remote_unavailable");
        }
        var front = CallJourney.front(train, 1);
        //noinspection resource
        var dimension = player.serverLevel().dimension();
        if (front.node1 == null || !dimension.equals(front.node1.getLocation().getDimension())) {
            return TrainClaims.message("remote_unavailable");
        }
        if (TemporaryTrains.hasPassengers(train) || TrainActivity.hasDriver(train)
            || train.navigation.destination != null || NavigationTrips.busy(player, train.id)
            || NavigationTrips.holdForBoarding(train)) {
            return TrainClaims.message("remote_busy");
        }
        Vec3 position = player.position();
        var targets = nearbyTargets(train, dimension, position);
        boolean wasPaused = train.runtime.paused;
        train.runtime.paused = true;
        boolean dispatched = false;
        try {
            for (var target : targets) {
                var path = target.withEdgePoint(() -> train.navigation.findPathTo(target, Double.MAX_VALUE));
                if (path == null || (!train.doubleEnded && path.distance < 0)) {
                    continue;
                }

                BlockPos pos = BlockPos.containing(target.location);
                GlobalPos destination = GlobalPos.of(dimension, pos);
                if (Math.abs(path.distance) <= ALREADY_THERE && Math.abs(train.speed) <= POSITION_EPSILON) {
                    NavigationTrips.recordRemoteCall(player, train, destination, null, wasPaused);
                    return TrainClaims.message("remote_already_here", train.name, pos.getX(), pos.getY(), pos.getZ());
                }
                if (train.navigation.startNavigation(path) >= 0) {
                    int arrivalEnd = path.distance < 0 ? -1 : 1;
                    var geometry = NavigationTrips.route(target, path, CallJourney.front(train, arrivalEnd));
                    target.trackRemoteCall();
                    NavigationTrips.recordRemoteCall(player, train, destination,
                        new NavigationTrips.Plan(target, path, geometry, target, arrivalEnd), wasPaused);
                    DriverCruise.end(train);
                    Create.RAILWAYS.markTracksDirty();
                    dispatched = true;
                    return TrainClaims.message("remote_dispatched", train.name, pos.getX(), pos.getY(), pos.getZ());
                }
            }
        } finally {
            if (!dispatched) {
                train.runtime.paused = wasPaused;
            }
        }
        return TrainClaims.message("remote_no_route");
    }

    static List<RemoteTrackDestination> nearbyTargets(Train train, ResourceKey<Level> dimension, Vec3 player,
                                                     double maxDistanceSqr) {
        TrackGraph graph = train.graph;
        var index = ((TrackSpatialIndex.Owner) graph).skyrail$trackIndex();
        List<RemoteTrackDestination> nearby = new ArrayList<>();
        for (var edge : index.nearby(dimension, player, Math.sqrt(maxDistanceSqr))) {
            double length = edge.getLength();
            if (length <= 2 * POSITION_EPSILON) continue;
            var reverse = graph.getConnectionsFrom(edge.node2).get(edge.node1);
            if (reverse == null) continue;
            double min = POSITION_EPSILON / length;
            double fraction = closestFraction(graph, edge, player, min, 1 - min);
            if (player.distanceToSqr(edge.getPosition(graph, fraction)) <= maxDistanceSqr)
                nearby.add(new RemoteTrackDestination(graph, edge, reverse, fraction));
        }
        nearby.sort(Comparator.comparingDouble(target -> player.distanceToSqr(target.location)));
        return nearby;
    }

    // 远程叫车可以继续尝试更远的可达轨道，保留全图搜索和列车两端限制。
    private static List<RemoteTrackDestination> nearbyTargets(Train train, ResourceKey<Level> dimension, Vec3 player) {
        TrackGraph graph = train.graph;
        var front = CallJourney.front(train, 1);
        var back = CallJourney.front(train, -1);
        List<RemoteTrackDestination> targets = new ArrayList<>();
        for (var location : graph.getNodes()) {
            if (!dimension.equals(location.getDimension())) {
                continue;
            }
            TrackNode node = graph.locateNode(location);
            for (var edge : graph.getConnectionsFrom(node).values()) {
                double length = edge.getLength();
                if (edge.isInterDimensional() || length <= 2 * POSITION_EPSILON) {
                    continue;
                }
                TrackEdge reverse = graph.getConnectionsFrom(edge.node2).get(node);
                if (reverse == null) {
                    continue;
                }

                double min = POSITION_EPSILON / length;
                double max = 1 - min;
                // On the starting edge Create can only approach a point ahead of the leading bogey.
                if (edge == front.edge) {
                    min = Math.max(min, front.position / length);
                }
                if (train.doubleEnded && reverse == back.edge) {
                    min = Math.max(min, 1 - back.position / length);
                }
                if (min <= max) {
                    double fraction = closestFraction(graph, edge, player, min, max);
                    targets.add(new RemoteTrackDestination(graph, edge, reverse, fraction));
                }
            }
        }
        targets.sort(Comparator.comparingDouble(target -> player.distanceToSqr(target.location)));
        return targets;
    }

    private static double closestFraction(TrackGraph graph, TrackEdge edge, Vec3 player, double min, double max) {
        // Project onto each segment of Create's curve, then refine around the closest segment.
        int segments = edge.isTurn() ? Math.max(8, edge.getTurn().getSegmentCount()) : 8;
        double bestFraction = min;
        double bestDistance = player.distanceToSqr(edge.getPosition(graph, min));
        double step = (max - min) / segments;
        Vec3 start = edge.getPosition(graph, min);
        for (int i = 0; i < segments; i++) {
            double from = min + i * step;
            Vec3 end = edge.getPosition(graph, from + step);
            Vec3 segment = end.subtract(start);
            double along = segment.lengthSqr() == 0 ? 0
                : Math.clamp(player.subtract(start).dot(segment) / segment.lengthSqr(), 0, 1);
            double fraction = from + along * step;
            double distance = player.distanceToSqr(edge.getPosition(graph, fraction));
            if (distance < bestDistance) {
                bestDistance = distance;
                bestFraction = fraction;
            }
            start = end;
        }

        double left = Math.max(min, bestFraction - step);
        double right = Math.min(max, bestFraction + step);
        for (int i = 0; i < 16; i++) {
            double first = (2 * left + right) / 3;
            double second = (left + 2 * right) / 3;
            if (player.distanceToSqr(edge.getPosition(graph, first))
                < player.distanceToSqr(edge.getPosition(graph, second))) {
                right = second;
            } else {
                left = first;
            }
        }
        double refined = (left + right) / 2;
        return player.distanceToSqr(edge.getPosition(graph, refined)) < bestDistance ? refined : bestFraction;
    }

    public static Component emergencyStop(Train train) {
        NavigationTrips.interruptTemporary(train);
        train.runtime.paused = true;
        SignalControl.cancelNavigation(train);
        DriverCruise.end(train);
        for (var carriage : train.carriages) {
            carriage.forEachPresentEntity(entity -> {
                if (entity.getControllingPlayer().isPresent()) {
                    entity.setControllingPlayer(null);
                }
            });
        }
        MotionResolver.park(train, ConstraintSource.EMERGENCY);
        Create.RAILWAYS.markTracksDirty();
        return TrainClaims.message("emergency_stopped", train.name);
    }

    private RegistryTrainControls() {}
}
