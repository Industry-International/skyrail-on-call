package com.xkmxz.skyrail_on_call.server.train.journey;

import com.crystaelix.simurail.content.bogey.PhysicsBogeyBlockEntity;
import com.simibubi.create.content.trains.entity.TravellingPoint;
import com.simibubi.create.content.trains.station.GlobalStation;
import com.simibubi.create.infrastructure.config.AllConfigs;
import com.xkmxz.skyrail_on_call.config.Config;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.companion.math.BoundingBox3d;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import java.util.ArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3dc;

final class PhysicsStationCruise {
    enum LimitReason { CRUISE_GEAR, WAITING_AT_STATION, NO_TRACK, INVALID_TRACK_GRAPH, OCCUPIED_PATH,
        REACHED_STATION, APPROACHING_STATION, CLEAR_TRACK_LENGTH, CURVE }

    record SpeedLimit(double speed, LimitReason reason) {}

    private static final String TEXT = "skyrail_on_call.station.";
    private static final double STEP = 0.5;
    private static final double STOP_RANGE = 0.5;
    private static final double BRAKING_DECELERATION = 1.5;
    private static final double SAME_PLATFORM = 2;

    private int seconds;
    boolean skipAll;
    boolean reverse;
    private boolean skipNext;
    private StationStops.Stop waitingAt;
    private Vec3 bypassed;
    private long departure;

    int seconds() {
        return seconds == 0 ? Config.stationStopSeconds() : seconds;
    }

    void configure(int seconds, boolean skipAll, boolean reverse) {
        this.seconds = seconds;
        if (this.reverse != reverse || skipAll) {
            depart();
            skipNext = false;
        }
        this.skipAll = skipAll;
        this.reverse = reverse;
    }

    void skip(ServerPlayer player) {
        if (waitingAt != null) {
            depart();
            player.displayClientMessage(Component.translatable(TEXT + "depart"), true);
        } else if (!skipAll) {
            skipNext = true;
            player.displayClientMessage(Component.translatable(TEXT + "skip_next"), true);
        }
    }

    private void depart() {
        if (waitingAt != null) bypassed = waitingAt.position();
        waitingAt = null;
    }

    void end() {
        depart();
        skipNext = false;
    }

    SpeedLimit limit(ServerPlayer player, ServerSubLevel vehicle, PhysicsBogeyBlockEntity bogey, int drive,
                     Direction forward, Vector3dc worldForward, double speed, double speedLimit) {
        var level = player.serverLevel();
        if (waitingAt != null) {
            long remaining = departure - level.getGameTime();
            if (remaining > 0) {
                if (level.getGameTime() % 20 == 0) {
                    player.displayClientMessage(Component.translatable(TEXT + "holding", waitingAt.displayName(),
                        (remaining + 19) / 20), true);
                }
                return new SpeedLimit(0, LimitReason.WAITING_AT_STATION);
            }
            depart();
        }
        if (bogey.isDerailed() || !bogey.hasTrack()) return new SpeedLimit(0, LimitReason.NO_TRACK);
        boolean front = (bogey.getFacing() == forward) == (drive > 0);
        var axle = bogey.getAxle(front);
        var graph = axle.getTrackGraph();
        var point = axle.getTrackPoint();
        if (graph == null || point == null || point.edge == null || point.edge.isInterDimensional()
            || !point.node1.getLocation().getDimension().equals(level.dimension())) {
            return new SpeedLimit(0, LimitReason.INVALID_TRACK_GRAPH);
        }

        Vec3 origin = point.getPosition(graph);
        if (bypassed != null && bypassed.distanceToSqr(origin) > 16) bypassed = null;
        var scout = new TravellingPoint(point.node1, point.node2, point.edge, point.position, point.upsideDown);
        var tangent = scout.edge.getDirectionAt(scout.position);
        int direction = tangent.dot(new Vec3(worldForward.x(), worldForward.y(), worldForward.z())) * drive >= 0
            ? 1 : -1;
        double planningSpeed = Math.max(speed, speedLimit);
        double lookAhead = Math.clamp(planningSpeed * planningSpeed / (2 * BRAKING_DECELERATION)
            + planningSpeed / 10 + 3, 6, 256);
        double clear = 0;
        double curve = point.edge.isTurn() ? 0 : Double.POSITIVE_INFINITY;
        var path = new ArrayList<Vec3>();
        StationStops.Stop stop = null;
        while (clear < lookAhead) {
            Vec3 from = scout.getPosition(graph);
            StationStops.Stop[] station = {null};
            double offset = clear;
            var reason = CallJourney.advance(graph, scout, direction * STEP, null,
                skipAll || stop != null ? null : (distance, edgePoint) -> {
                    if (edgePoint.getFirst() instanceof GlobalStation site
                        && site.canApproachFrom(edgePoint.getSecond().getSecond())) {
                        var edge = scout.edge;
                        Vec3 at = edge.getPosition(graph, site.getLocationOn(edge) / edge.getLength());
                        if (accepts(at)) station[0] = new StationStops.Stop(at, Component.literal(site.name),
                            offset + from.distanceTo(at));
                    }
                    return false;
                }, true);
            if (reason != CallJourney.StopReason.NONE) break;
            Vec3 to = scout.getPosition(graph);
            BlockPos pos = BlockPos.containing(to);
            if (!level.hasChunkAt(pos) || !level.getWorldBorder().isWithinBounds(pos)
                || blockedBySubLevel(level, vehicle, from, to)) break;
            if (scout.edge.isTurn()) curve = Math.min(curve, clear);
            if (!skipAll && stop == null) {
                var callSign = CallJourney.boundStop(level, from, to);
                stop = station[0];
                if (callSign != null && accepts(callSign.position())
                    && (stop == null || clear + callSign.distance() < stop.distance())) {
                    stop = new StationStops.Stop(callSign.position(), Component.translatable(TEXT + "call_sign"),
                        clear + callSign.distance());
                }
            }
            path.add(to);
            clear += STEP;
        }
        if (!RailTraffic.canSpawn(level, path)) return new SpeedLimit(0, LimitReason.OCCUPIED_PATH);
        double stationLimit = Double.POSITIVE_INFINITY;
        if (stop != null) {
            if (skipNext) {
                if (stop.distance() <= Math.max(STOP_RANGE, speed / 20 + STEP)) {
                    bypassed = stop.position();
                    skipNext = false;
                }
            } else {
                if (stop.distance() <= STOP_RANGE) {
                    if (speed <= 0.2) {
                        waitingAt = stop;
                        departure = level.getGameTime() + 20L * seconds();
                        player.displayClientMessage(Component.translatable(TEXT + "holding", stop.displayName(),
                            seconds()), true);
                    }
                    return new SpeedLimit(0, LimitReason.REACHED_STATION);
                }
                stationLimit = Math.sqrt(2 * BRAKING_DECELERATION * (stop.distance() - STOP_RANGE / 2));
            }
        }
        double clearTrackLimit = Math.sqrt(2 * BRAKING_DECELERATION * Math.max(0, clear - 0.25));
        double turnSpeed = Math.min(speedLimit, AllConfigs.server().trains.trainTurningTopSpeed.get());
        double curveLimit = Math.sqrt(turnSpeed * turnSpeed + 2 * BRAKING_DECELERATION * curve);
        double target = Math.min(Math.min(speedLimit, stationLimit), Math.min(clearTrackLimit, curveLimit));
        if (target == speedLimit) return new SpeedLimit(target, LimitReason.CRUISE_GEAR);
        if (target == stationLimit) return new SpeedLimit(target, LimitReason.APPROACHING_STATION);
        if (target == clearTrackLimit) return new SpeedLimit(target, LimitReason.CLEAR_TRACK_LENGTH);
        return new SpeedLimit(target, LimitReason.CURVE);
    }

    private boolean accepts(Vec3 position) {
        return bypassed == null || bypassed.distanceToSqr(position) > SAME_PLATFORM * SAME_PLATFORM;
    }

    private static boolean blockedBySubLevel(ServerLevel level, ServerSubLevel vehicle, Vec3 from, Vec3 to) {
        var corridor = new AABB(from, to).inflate(0.75, 0, 0.75).expandTowards(0, 2, 0);
        for (var other : Sable.HELPER.getAllIntersecting(level, new BoundingBox3d(corridor))) {
            if (other != vehicle && !other.isRemoved()) return true;
        }
        return false;
    }
}
