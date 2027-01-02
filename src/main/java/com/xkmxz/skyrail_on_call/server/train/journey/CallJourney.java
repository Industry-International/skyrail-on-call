package com.xkmxz.skyrail_on_call.server.train.journey;

import static com.xkmxz.skyrail_on_call.server.train.lifecycle.LoadedChunks.hasLoadedChunk;

import com.simibubi.create.AllBlocks;
import com.simibubi.create.Create;
import com.simibubi.create.content.trains.entity.Train;
import com.simibubi.create.content.trains.entity.TravellingPoint;
import com.simibubi.create.content.trains.graph.TrackGraph;
import com.simibubi.create.content.trains.signal.SignalBoundary;
import com.simibubi.create.content.trains.station.GlobalStation;
import com.xkmxz.skyrail_on_call.config.Config;
import com.xkmxz.skyrail_on_call.server.callsign.BoundCallStops;
import com.xkmxz.skyrail_on_call.server.callsign.CallStopNames;
import com.xkmxz.skyrail_on_call.server.callsign.StationBindings;
import com.xkmxz.skyrail_on_call.server.train.lifecycle.TemporaryTrains;
import com.xkmxz.skyrail_on_call.server.train.lifecycle.TrainPlacement;
import com.xkmxz.skyrail_on_call.server.train.motion.ConstraintSource;
import com.xkmxz.skyrail_on_call.server.train.motion.MotionResolver;
import com.xkmxz.skyrail_on_call.server.train.motion.MotionSource;
import com.xkmxz.skyrail_on_call.server.train.navigation.NavigationTrips;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainActivity;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainChange;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainRuntime;
import com.xkmxz.skyrail_on_call.server.train.safety.TrainBodyGrid;
import com.xkmxz.skyrail_on_call.server.train.signal.SignalControl;
import com.xkmxz.skyrail_on_call.server.train.traffic.RailTraffic;
import com.xkmxz.skyrail_on_call.train.state.JourneyState.Phase;
import com.xkmxz.skyrail_on_call.train.state.JourneyState;
import com.xkmxz.skyrail_on_call.train.state.TemporaryTrain;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;

public final class CallJourney {
    private static final double EPSILON = 0.001;
    private static final double APPROACH_SPEED = 0.25;
    private static final double MIN_LOOK_AHEAD = 10;
    private static final double MAX_LOOK_AHEAD = 256;
    private static final double SCOUT_STEP = 0.5;
    private static final double MIN_ACCELERATION = 0.001;

    public enum StopReason { NONE, SIGNAL, TRAIN, JUNCTION, TRACK_END, UNLOADED, BORDER, PORTAL, NO_TRACK, REVERSING, DOCK_FAILED }

    private record TrackAhead(double clearDistance, double distanceToCurve, StopReason reason,
                              StationStops.Stop stop) {}

    public record BoundStop(BlockPos track, Vec3 position, double distance) {}

    public static final int MAX_APPROACH_DISTANCE = 256;

    @SuppressWarnings("BooleanMethodIsAlwaysInverted")
    public static boolean followTrack(TrackGraph graph, TravellingPoint point, double distance) {
        return advance(graph, point, distance, null, null, false) == StopReason.NONE;
    }

    public static boolean validateBoarding(MinecraftServer server, Train train, TemporaryTrain data, JourneyState journey, long now) {
        if (journey.phase() != Phase.WAITING && journey.phase() != Phase.BOARDING) return true;
        var sign = data.skyrail$station();
        var level = sign == null ? null : server.getLevel(sign.dimension());
        var link = level == null ? null : StationBindings.get(level).at(sign.pos());
        if (link == null && journey.platform() == null) return true;
        if (link != null && link.track().equals(journey.stop())
            && (journey.platform() == null || link.id().equals(journey.platform()))
            && train.graph != null && StationStops.ensureDocked(train, link.station(train.graph), journey.direction())) return true;
        failApproach(server, train, journey, now);
        return false;
    }

    public static boolean tick(MinecraftServer server, Train train, TemporaryTrain data, JourneyState journey,
                               boolean occupied, long now, long timeout) {
        if (occupied && !journey.carriedPassenger()) {
            journey.markCarriedPassenger();
            Create.RAILWAYS.markTracksDirty();
        }
        boolean controlling = TrainActivity.hasDriver(train);
        if (journey.carriedPassenger() && !occupied && journey.phase() != Phase.EMPTY) {
            change(train, journey, Phase.EMPTY, now);
        } else if (controlling && (occupied || !journey.carriedPassenger())) {
            change(train, journey, Phase.MANUAL, now);
        }

        boolean mayExpire = false;
        switch (journey.phase()) {
            case APPROACH -> {
                if (SignalControl.stoppedAtSignal(train) && journey.countSignalWait() >= Config.maxWaitTicks()) {
                    NavigationTrips.signalTimeout(server, train.owner, data.skyrail$station());
                    abortApproach(server, train, journey, now);
                    if (data.skyrail$journey() != null) NavigationTrips.releaseCall(train);
                    break;
                }
                int approachTimeout = 20 * Config.Performance.APPROACH_SECONDS.get();
                boolean traffic = RailTraffic.waiting(train);
                if (traffic || SignalControl.pauseTimeout(train)) journey.pauseApproach(traffic);
                if (journey.approachAge(now) >= approachTimeout + Config.maxWaitTicks()) {
                    TrainRuntime.debug().record("进站超时", "train=" + train.id + " absoluteAge=" + journey.approachAge(now)
                        + " trafficWaitTicks=" + journey.trafficWaitTicks() + " traffic=" + traffic
                        + " signal=" + SignalControl.stoppedAtSignal(train));
                    if (train.owner != null && data.skyrail$station() != null) {
                        NavigationTrips.dispatchFailed(train.owner, data.skyrail$station(), "call_approach_failed");
                    }
                    failApproach(server, train, journey, now);
                    if (data.skyrail$journey() != null) NavigationTrips.releaseCall(train);
                    break;
                }
                ServerLevel level = server.getLevel(data.skyrail$station().dimension());
                if (level == null || train.graph == null || train.derailed || now - journey.phaseSince() >= approachTimeout) {
                    failApproach(server, train, journey, now);
                } else {
                    // 旧存档缺少进站侧和区块票据，绑定站台只允许已经对位的车头完成停靠。
                    boolean legacyPlatform = !journey.graphApproach() && (journey.platform() != null
                        || StationBindings.get(level).at(data.skyrail$station().pos()) != null);
                    var stop = journey.graphApproach() || legacyPlatform
                        ? TrainPlacement.stopAnchor(level, data.skyrail$station(), journey.stop()) : null;
                    if (legacyPlatform && (stop == null || stop.platform() == null || journey.direction() != 1
                        || journey.platform() != null && !journey.platform().equals(stop.platform().id)
                        || !StationStops.parked(train, stop.platform()))) {
                        failApproach(server, train, journey, now);
                        break;
                    }
                    double remaining = journey.graphApproach() ? distanceAlongTrack(stop, train, journey, ApproachRoute.of(train))
                        : legacyPlatform ? 0 : distanceToStop(train, journey);
                    boolean unresolved = journey.graphApproach() && journey.direction() == 1 && Double.isNaN(remaining);
                    TemporaryTrains.junctionPending(train, unresolved);
                    if (unresolved) {
                        MotionResolver.park(train, ConstraintSource.JOURNEY);
                    } else if (!Double.isFinite(remaining)) {
                        failApproach(server, train, journey, now);
                    } else if (remaining <= EPSILON && (remaining <= 0 || stop == null || stop.platform() == null
                        || StationStops.headAligned(train, stop.platform()))) {
                        SignalControl.release(train);
                        MotionResolver.park(train, ConstraintSource.STATION);
                        if (stop != null && stop.platform() != null && !StationStops.arrive(train, stop.platform(), 1)) {
                            failApproach(server, train, journey, now);
                            break;
                        }
                        Vec3 origin = stop != null && stop.platform() != null
                            ? stop.point().getPosition(train.graph) : Vec3.atBottomCenterOf(journey.stop());
                        StationStops.of(train).leaveOrigin(origin, journey.direction());
                        change(train, journey, occupied && !NavigationTrips.holdForBoarding(train) ? Phase.CRUISE : Phase.WAITING, now);
                        var owner = train.owner;
                        var caller = owner == null ? null : server.getPlayerList().getPlayer(owner);
                        //noinspection resource
                        if (caller != null && caller.serverLevel() == level) {
                            caller.displayClientMessage(net.minecraft.network.chat.Component
                                .translatable("skyrail_on_call.called"), true);
                        }
                    } else {
                        cruise(train, level, MotionSource.NAVIGATION, journey.direction(), remaining, APPROACH_SPEED, null);
                    }
                }
            }
            case WAITING, EMPTY -> {
                if (occupied) {
                    change(train, journey, Phase.CRUISE, now);
                } else {
                    mayExpire = train.speed == 0;
                }
                if (train.speed != 0) {
                    MotionResolver.drive(train, MotionSource.IDLE, Math.copySign(Math.max(0, Math.abs(train.speed) - acceleration(train)), train.speed));
                }
            }
            // 兼容更新前在上车等待阶段保存的列车。
            case BOARDING -> change(train, journey, occupied ? Phase.CRUISE : Phase.WAITING, now);
            case CRUISE -> {
                int direction = StationStops.reverses(train) ? -journey.direction() : journey.direction();
                var front = front(train, train.speed * direction < 0 ? -direction : direction);
                ServerLevel level = front.node1 == null ? null : server.getLevel(front.node1.getLocation().getDimension());
                if (level != null) {
                    if (driveFromCab(train, level, direction, Config.maxCruiseSpeed()) == StopReason.DOCK_FAILED) {
                        change(train, journey, Phase.MANUAL, now);
                    }
                } else {
                    MotionResolver.park(train, ConstraintSource.JOURNEY);
                }
            }
            case MANUAL -> mayExpire = !occupied && !controlling && train.speed == 0;
        }

        long since = data.skyrail$emptySince();
        long next = mayExpire ? (since < 0 || since > now ? now : since) : -1;
        if (since != next) {
            data.skyrail$emptySince(next);
            Create.RAILWAYS.markTracksDirty();
        }
        return mayExpire && now - next >= timeout;
    }

    private static double distanceToStop(Train train, JourneyState journey) {
        var carriage = train.carriages.getFirst();
        Vec3 center = carriage.getLeadingPoint().getPosition(train.graph)
            .add(carriage.leadingBogey().trailing().getPosition(train.graph)).scale(0.5);
        return (Vec3.atBottomCenterOf(journey.stop()).subtract(center))
            .dot(Vec3.atLowerCornerOf(journey.axis().getNormal())) * journey.direction();
    }

    public static void abortApproach(MinecraftServer server, Train train, JourneyState journey, long now) {
        SignalControl.release(train);
        MotionResolver.park(train, ConstraintSource.JOURNEY);
        // 旧存档和早期复用车辆可能缺少站台 ID。
        var platform = journey.platform();
        if (platform == null) {
            var sign = TemporaryTrains.data(train).skyrail$station();
            var level = sign == null ? null : server.getLevel(sign.dimension());
            var link = level == null ? null : StationBindings.get(level).at(sign.pos());
            if (link == null) {
                change(train, journey, Phase.EMPTY, now);
                return;
            }
            platform = link.id();
        }
        StationStops.releasePlatform(train, platform);
        NavigationTrips.releaseCall(train);
    }

    private static void failApproach(MinecraftServer server, Train train, JourneyState journey, long now) {
        abortApproach(server, train, journey, now);
        var caller = train.owner == null ? null : server.getPlayerList().getPlayer(train.owner);
        if (caller != null) {
            caller.displayClientMessage(Component.translatable("skyrail_on_call.call_approach_failed"), true);
        }
    }

    /** NaN 表示道岔选择缺失或已失效，允许停车后重新选路。其他不可达情况返回正无穷。 */
    public static double distanceAlongTrack(TrainPlacement.TrackAnchor stop, Train train, JourneyState journey, ApproachRoute route) {
        if (stop == null || stop.graph() != train.graph || stop.forward() != journey.axis()
            || !stop.allows(journey.arrivalSide())
            || !java.util.Objects.equals(journey.platform(), stop.platform() == null ? null : stop.platform().id)) {
            return Double.POSITIVE_INFINITY;
        }
        int direction = journey.direction();
        if (stop.platform() != null && direction != 1) return Double.POSITIVE_INFINITY;
        return approachDistance(stop, front(train, direction), direction, journey.arrivalSide(), route);
    }

    public static boolean canApproachPlatform(TrainPlacement.TrackAnchor stop, TravellingPoint head, int side, ApproachRoute route) {
        return stop.platform() != null && stop.allows(side)
            && Double.isFinite(approachDistance(stop, head, 1, side, route));
    }

    private static double approachDistance(TrainPlacement.TrackAnchor stop, TravellingPoint head, int direction, int side, ApproachRoute route) {
        var graph = stop.graph();
        TravellingPoint target = copy(stop.point());
        double wheelOffset = AllBlocks.SMALL_BOGEY.get().getWheelPointSpacing() / 2;
        if (stop.platform() == null && !followTrack(graph, target, wheelOffset * side)) {
            return Double.POSITIVE_INFINITY;
        }
        // 站台只接受指定的有向边。普通叫车牌仍允许从任一侧接近。
        var platform = stop.platform();
        TravellingPoint scout = copy(head);
        var platformProbe = platform == null ? null : new PlatformProbe(platform, route);
        for (double distance = 0; distance <= MAX_APPROACH_DISTANCE + 2; distance += SCOUT_STEP) {
            double delta = distanceOnEdge(scout, target, direction);
            if (platform != null && Double.isFinite(delta) && !platform.canApproachFrom(scout.node2)) {
                return Double.POSITIVE_INFINITY;
            }
            if (Math.abs(delta) <= EPSILON) {
                return distance;
            }
            if (delta > 0 && Double.isFinite(delta) && !scout.edge.isTurn()) {
                return distance + delta;
            }

            TravellingPoint before = copy(scout);
            var reason = advance(graph, scout, direction * SCOUT_STEP, null,
                platformProbe == null ? null : platformProbe.listener, false, null, 0, route);
            if (reason == StopReason.JUNCTION) return Double.NaN;
            if (platformProbe != null && platformProbe.crossed) {
                if (reason == StopReason.PORTAL
                    || !platform.canApproachFrom(scout.node2)) return Double.POSITIVE_INFINITY;
                return distance + platformProbe.distance(graph, before, SCOUT_STEP, null);
            }
            if (reason != StopReason.NONE) break;
            if (delta > 0 && distanceOnEdge(scout, target, direction) <= 0) {
                if (platform != null && !platform.canApproachFrom(scout.node2)) return Double.POSITIVE_INFINITY;
                // Create uses a scaled Bezier parameter for position on a curve.
                // Search the last step in movement units so braking uses the distance the train can actually travel.
                double low = 0;
                double high = SCOUT_STEP;
                while (high - low > EPSILON / 4) {
                    double mid = (low + high) / 2;
                    var probe = copy(before);
                    if (followRoute(graph, probe, direction * mid, route)
                        && distanceOnEdge(probe, target, direction) > 0) {
                        low = mid;
                    } else {
                        high = mid;
                    }
                }
                return distance + low;
            }
        }
        return Double.POSITIVE_INFINITY;
    }

    // 跨边时起点和终点可能都不在站台边上。用 Create 的过点事件二分实际行驶距离。
    private static final class PlatformProbe {
        private boolean crossed;
        private final TravellingPoint.IEdgePointListener listener;

        private final ApproachRoute route;

        PlatformProbe(GlobalStation platform) {
            this(platform, ApproachRoute.EMPTY);
        }

        PlatformProbe(GlobalStation platform, ApproachRoute route) {
            this.route = route;
            listener = (offset, point) -> {
                if (point.getFirst() != platform) return false;
                crossed = true;
                return true;
            };
        }

        double distance(TrackGraph graph, TravellingPoint from, double step, @Nullable SignalControl.Scan signals) {
            double low = 0;
            double high = step;
            // 只回放本次巡航确认过的分支，不重新选择出口或预留信号区段。
            if (signals != null && !reaches(graph, from, step, signals)) return Double.POSITIVE_INFINITY;
            while (high - low > EPSILON / 4) {
                double mid = (low + high) / 2;
                if (reaches(graph, from, mid, signals)) high = mid;
                else low = mid;
            }
            return high;
        }

        private boolean reaches(TrackGraph graph, TravellingPoint from, double distance, SignalControl.Scan signals) {
            crossed = false;
            var reason = advance(graph, copy(from), distance, null, listener, false, signals, 0, route);
            return crossed && reason != StopReason.JUNCTION && reason != StopReason.PORTAL;
        }
    }

    private static double distanceOnEdge(TravellingPoint scout, TravellingPoint target, int direction) {
        if (scout.edge == target.edge) {
            return (target.position - scout.position) * direction;
        }
        if (scout.node1 == target.node2 && scout.node2 == target.node1) {
            double reversePosition = (1 - target.position / target.edge.getLength()) * scout.edge.getLength();
            return (reversePosition - scout.position) * direction;
        }
        return Double.POSITIVE_INFINITY;
    }

    public static StopReason driveFromCab(Train train, ServerLevel level, int direction, double speedLimit) {
        if (MotionResolver.rejects(train, MotionSource.CRUISE)) return StopReason.NONE;
        if (train.graph == null || train.derailed || front(train, direction).edge == null) {
            MotionResolver.park(train, ConstraintSource.TRACK);
            return StopReason.NO_TRACK;
        }
        if (train.speed * direction < 0) {
            double slowing = Math.max(0, Math.abs(train.speed) - acceleration(train));
            StopReason reason = cruise(train, level, MotionSource.CRUISE, -direction, Double.POSITIVE_INFINITY, slowing, null);
            return reason == StopReason.NONE ? StopReason.REVERSING : reason;
        }
        double slowing = Math.abs(train.speed) - acceleration(train);
        StopReason reason = cruise(train, level, MotionSource.CRUISE, direction, Double.POSITIVE_INFINITY,
            Math.max(speedLimit, slowing), StationStops.of(train));
        if (train.speed != 0 && train.currentStation != null) {
            train.leaveStation();
        }
        return reason;
    }

    private static StopReason cruise(Train train, ServerLevel level, MotionSource source, int direction,
                                     double remaining, double speedLimit, @Nullable StationStops stops) {
        if (MotionResolver.rejects(train, source)) return StopReason.NONE;
        if (stops != null && front(train, direction).edge != null
            && stops.waiting(train, level, direction, front(train, direction).getPosition(train.graph))) {
            MotionResolver.park(train, ConstraintSource.STATION);
            return StopReason.NONE;
        }
        if (stops != null && stops.consumeDockFailure(train, level)) return StopReason.DOCK_FAILED;
        double acceleration = acceleration(train);
        double nextSpeed = Math.min(speedLimit, Math.abs(train.speed) + acceleration);
        double lookAhead = Math.clamp(nextSpeed * nextSpeed / (2 * acceleration) + nextSpeed + SCOUT_STEP,
            MIN_LOOK_AHEAD, MAX_LOOK_AHEAD);
        var obstacles = TrainBodyGrid.bodies(train, level.dimension());
        var signals = new SignalControl.Scan(train, train.graph, direction, Double.isInfinite(remaining));
        TrackAhead ahead = signals.recoveringEntry()
            ? new TrackAhead(0, Double.POSITIVE_INFINITY, StopReason.SIGNAL, null)
            : scanTrack(train, level, direction, lookAhead, remaining, obstacles, signals,
            stops != null && !StationStops.skips(train) ? stops : null);
        double available = Math.min(remaining, ahead.clearDistance());
        double station = Double.POSITIVE_INFINITY;
        if (stops != null) {
            station = stops.limit(train, level, ahead.stop(), available);
            available = Math.min(available, station);
            if (stops.consumeDockFailure(train, level)) return StopReason.DOCK_FAILED;
        }
        double braking = Math.min(available, brakingLimit(acceleration, available, 0));
        double curve = Double.POSITIVE_INFINITY;
        if (ahead.distanceToCurve() < Double.POSITIVE_INFINITY) {
            double turnSpeed = Math.min(speedLimit, train.maxTurnSpeed());
            curve = brakingLimit(acceleration, ahead.distanceToCurve(), turnSpeed);
        }
        double target = Math.min(speedLimit, Math.min(braking, curve));
        double traffic = RailTraffic.speedLimit(train, direction, Math.min(nextSpeed, target), remaining, obstacles, signals);
        // 保留原有停车原因判定，分别记录参与取最小值的上限。
        var speedSource = source == MotionSource.CRUISE ? ConstraintSource.CRUISE : ConstraintSource.JOURNEY;
        MotionResolver.limit(train, direction, speedLimit, ahead.reason(), speedSource);
        if (available == station && Double.isFinite(station))
            MotionResolver.limit(train, direction, braking, ahead.reason(), ConstraintSource.STATION);
        if (available == remaining && Double.isFinite(remaining))
            MotionResolver.limit(train, direction, braking, ahead.reason(), ConstraintSource.JOURNEY);
        if (available == ahead.clearDistance()) {
            var obstacle = switch (ahead.reason()) {
                case SIGNAL -> ConstraintSource.SIGNAL;
                case TRAIN -> ConstraintSource.SAFETY;
                default -> ConstraintSource.TRACK;
            };
            MotionResolver.limit(train, direction, braking, ahead.reason(), obstacle);
        }
        if (Double.isFinite(curve))
            MotionResolver.limit(train, direction, curve, ahead.reason(), ConstraintSource.TRACK);
        MotionResolver.limit(train, direction, traffic, StopReason.TRAIN, ConstraintSource.TRAFFIC);
        MotionResolver.drive(train, source, direction * nextSpeed);
        double speed = Math.abs(train.speed);
        signals.finish(speed == 0 && ahead.reason() == StopReason.SIGNAL && ahead.clearDistance() == 0
            && (signals.passage() == SignalControl.Passage.WAIT || Double.isInfinite(remaining)), available);
        if (RailTraffic.waiting(train)) return StopReason.TRAIN;
        if (speed != 0) return StopReason.NONE;
        var reason = MotionResolver.stopReason(train, direction);
        return reason == StopReason.NONE ? ahead.reason() : reason;
    }

    private static double acceleration(Train train) {
        return Math.max(MIN_ACCELERATION, train.acceleration());
    }

    private static double brakingLimit(double acceleration, double distance, double endSpeed) {
        // 预留本刻位移，并允许到达弯道时保持允许的过弯速度。
        double base = endSpeed + acceleration;
        return Math.sqrt(base * base + 2 * acceleration * distance) - acceleration;
    }

    private static TrackAhead scanTrack(Train train, ServerLevel level, int direction, double lookAhead, double remaining,
                                        TrainBodyGrid.Obstacles obstacles, SignalControl.Scan signals,
                                        @Nullable StationStops stops) {
        TravellingPoint front = front(train, direction);
        if (front.edge == null || front.edge.isInterDimensional()) {
            return new TrackAhead(0, Double.POSITIVE_INFINITY,
                front.edge == null ? StopReason.NO_TRACK : StopReason.PORTAL, null);
        }
        TravellingPoint scout = copy(front);
        TravellingPoint rear = direction > 0 ? train.carriages.getLast().getTrailingPoint()
            : train.carriages.getFirst().getLeadingPoint();
        double curve = front.edge.isTurn() || (rear.edge != null && rear.edge.isTurn())
            ? 0 : Double.POSITIVE_INFINITY;
        double clear = 0;
        StopReason reason = StopReason.NONE;
        StationStops.Stop stop = null;
        Vec3 previous = scout.getPosition(train.graph);
        while (clear < lookAhead && clear < remaining) {
            Vec3 from = previous;
            var startEdge = scout.edge;
            double startPosition = scout.position;
            boolean upsideDown = scout.upsideDown;
            StationStops.Stop[] found = {null};
            double step = Math.min(SCOUT_STEP, remaining - clear);
            if (clear + step <= clear) break;
            signals.noteCrossing(scout, clear, step);
            reason = advance(train.graph, scout, direction * step, train,
                stops == null || stop != null ? null : (offset, edgePoint) -> {
                    if (edgePoint.getFirst() instanceof GlobalStation station && !station.assembling
                        && station.canApproachFrom(edgePoint.getSecond().getSecond())) {
                        var edge = scout.edge;
                        Vec3 at = edge.getPosition(train.graph, station.getLocationOn(edge) / edge.getLength());
                        boolean linked = StationBindings.get(level).bound(station);
                        if (linked && direction < 0) return false;
                        var name = linked ? CallStopNames.platformName(level, station) : null;
                        var candidate = new StationStops.Stop(at, name == null ? Component.literal(station.name) : name, null,
                            linked ? Math.abs(offset) : from.distanceTo(at), linked ? station : null);
                        if (stops.accepts(at)) {
                            found[0] = candidate;
                            if (stops.willStop()) {
                                signals.confirmDestination();
                                // 在绑定站台截断探测，避免同一步内继续探测站后的道岔或轨道尽头。
                                return linked;
                            }
                        }
                    }
                    return false;
                }, true, signals, clear);
            // 过点监听器主动截停也会令 advance 报告行程不足。
            boolean stoppedAtPlatform = found[0] != null && found[0].platform() != null && signals.atDestination();
            if (stoppedAtPlatform && reason == StopReason.TRACK_END) reason = StopReason.NONE;
            if (reason != StopReason.NONE) {
                break;
            }
            Vec3 to = scout.getPosition(train.graph);
            BlockPos position = BlockPos.containing(to);
            if (!hasLoadedChunk(level, position)) {
                reason = StopReason.UNLOADED;
                break;
            }
            if (!level.getWorldBorder().isWithinBounds(position)) {
                reason = StopReason.BORDER;
                break;
            }
            previous = to;
            if (obstacles.mayCollide(from, to) && train.findCollidingTrain(level, from, to, level.dimension()) != null) {
                reason = StopReason.TRAIN;
                break;
            }
            if (scout.edge.isTurn()) {
                curve = Math.min(curve, clear);
            }
            if (stops != null && stop == null) {
                BoundStop sign = boundStop(level, from, to);
                if (sign != null && stops.accepts(sign.position())
                    && (found[0] == null || sign.distance() < found[0].distance()
                        && sign.position().distanceToSqr(found[0].position()) > EPSILON * EPSILON)) {
                    stop = new StationStops.Stop(sign.position(), Component.translatable("skyrail_on_call.station.call_sign"),
                        CallStopNames.assignedName(level, sign.track()), clear + sign.distance());
                } else if (found[0] != null) {
                    stop = found[0].atDistance(clear + found[0].distance());
                    if (stop.platform() != null && stops.willStop() && (startEdge.isTurn() || startEdge != scout.edge)) {
                        var start = new TravellingPoint(startEdge.node1, startEdge.node2, startEdge, startPosition, upsideDown);
                        double offset = new PlatformProbe(stop.platform()).distance(train.graph, start, step, signals);
                        if (!Double.isFinite(offset)) {
                            stop = null;
                            reason = StopReason.JUNCTION;
                            break;
                        }
                        stop = stop.atDistance(clear + offset);
                    }
                }
            }
            clear = stoppedAtPlatform && stop != null ? stop.distance() : clear + step;
            if (clear >= remaining || stop != null && stops.willStop()) {
                signals.confirmDestination();
                break;
            }
        }
        if (signals.pending() && reason == StopReason.NONE) {
            // 制动视距外仅查询轨道图。无需访问远处区块、站台或实体。
            signals.findExit(level, scout, remaining - clear, stops, clear);
        }
        if (signals.pending()) {
            if (Double.isInfinite(remaining) && reason != StopReason.NONE && reason != StopReason.SIGNAL) {
                clear = Math.min(clear, signals.stopBeforeObstruction());
            } else if (signals.entry() <= clear) {
                clear = signals.entry();
                reason = StopReason.SIGNAL;
            }
            if (stop != null && stop.distance() > clear) stop = null;
        }
        return new TrackAhead(clear, curve, reason, stop);
    }

    public static BoundStop boundStop(ServerLevel level, Vec3 from, Vec3 to) {
        Vec3 movement = to.subtract(from);
        double lengthSquared = movement.lengthSqr();
        if (lengthSquared <= 1e-9) {
            return null;
        }
        for (BlockPos track : BlockPos.betweenClosed(BlockPos.containing(from.add(0, -1, 0)),
            BlockPos.containing(to.add(0, -1, 0)))) {
            if (!BoundCallStops.contains(level, track)
                || !(level.getBlockState(track).getBlock() instanceof com.simibubi.create.content.trains.track.ITrackBlock rail)) {
                continue;
            }
            Vec3 center = Vec3.atBottomCenterOf(track).add(0,
                1 + rail.getElevationAtCenter(level, track, level.getBlockState(track)), 0);
            double progress = center.subtract(from).dot(movement) / lengthSquared;
            if (progress >= -1e-5 && progress <= 1.00001
                && from.add(movement.scale(progress)).distanceToSqr(center) < 0.01) {
                return new BoundStop(track.immutable(), center,
                    Math.max(0, progress * Math.sqrt(lengthSquared)));
            }
        }
        return null;
    }

    public static TravellingPoint front(Train train, int direction) {
        return direction > 0 ? train.carriages.getFirst().getLeadingPoint()
            : train.carriages.getLast().getTrailingPoint();
    }

    private static TravellingPoint copy(TravellingPoint point) {
        return new TravellingPoint(point.node1, point.node2, point.edge, point.position, point.upsideDown);
    }

    public static boolean clearReroute(Train train, double distance, ApproachRoute route) {
        var probe = copy(front(train, 1));
        var scan = SignalControl.Scan.candidate(train, route);
        for (double clear = 0; clear < distance; clear += SCOUT_STEP) {
            double step = Math.min(SCOUT_STEP, distance - clear);
            if (advance(train.graph, probe, step, train, null, true, scan, clear, route) != StopReason.NONE) return false;
        }
        scan.confirmDestination();
        return scan.passage() == SignalControl.Passage.CLEAR;
    }

    public static SignalControl.Passage checkApproach(TrackGraph graph, TravellingPoint rear, double distance, ApproachRoute route,
                                                      @Nullable java.util.function.Consumer<String> blocked) {
        var section = SignalControl.spawnSection(graph, rear);
        if (section != SignalControl.Passage.CLEAR) {
            if (blocked != null) {
                var id = rear.edge.getEdgeData().getGroupAtPosition(graph, rear.position);
                blocked.accept("车尾区间 " + SignalControl.describeSection(id));
            }
            return section;
        }
        var scan = new SignalControl.Scan(null, graph, 1, false, route);
        var reason = advance(graph, rear, distance, null, null, true, scan, 0);
        if (reason == StopReason.SIGNAL) {
            if (blocked != null) blocked.accept(scan.obstructionDetail());
            return scan.passage();
        }
        if (reason != StopReason.NONE) return SignalControl.Passage.INVALID;
        // 已完整走到叫车目标，站后的信号不属于本次进站进路。
        scan.confirmDestination();
        return SignalControl.Passage.CLEAR;
    }

    public static StopReason advance(TrackGraph graph, TravellingPoint scout, double distance,
                              @SuppressWarnings("SameParameterValue") @Nullable Train train,
                              @Nullable TravellingPoint.IEdgePointListener stations, boolean signals) {
        return advance(graph, scout, distance, train, stations, signals, null, 0);
    }

    public static StopReason advance(TrackGraph graph, TravellingPoint scout, double distance, @Nullable Train train,
                                      @Nullable TravellingPoint.IEdgePointListener stations, boolean signals,
                                      @Nullable SignalControl.Scan scan, double clear) {
        return advance(graph, scout, distance, train, stations, signals, scan, clear, ApproachRoute.EMPTY);
    }

    public static StopReason advance(TrackGraph graph, TravellingPoint point, double distance, ApproachRoute route) {
        return advance(graph, point, distance, null, null, false, null, 0, route);
    }

    public static boolean followRoute(TrackGraph graph, TravellingPoint point, double distance, ApproachRoute route) {
        return advance(graph, point, distance, route) == StopReason.NONE;
    }

    private static StopReason advance(TrackGraph graph, TravellingPoint scout, double distance, @Nullable Train train,
                                      @Nullable TravellingPoint.IEdgePointListener stations, boolean signals,
                                      @Nullable SignalControl.Scan scan, double clear, ApproachRoute route) {
        if (!Double.isFinite(distance) || !Double.isFinite(scout.position) || scout.edge == null
            || !Double.isFinite(scout.edge.getLength()) || scout.edge.getLength() <= 0) return StopReason.NO_TRACK;
        var startEdge = scout.edge;
        double startPosition = scout.position;
        StopReason[] reason = {StopReason.NONE};
        double travelled = ProbeTravel.move(scout, graph, distance, (trackGraph, options) -> {
            if (!route.exits().isEmpty() && reason[0] == StopReason.NONE) {
                var exit = route.select(scout.node2, options.getSecond());
                if (exit != null) return exit;
            }
            if (scan != null && reason[0] == StopReason.NONE) {
                var selected = scan.select(scout, !signals, clear, options);
                if (selected != null) return selected;
            }
            reason[0] = scan != null && signals && scan.unknownJunction() ? StopReason.SIGNAL : StopReason.JUNCTION;
            return options.getSecond().getFirst();
        }, (offset, edgePoint) -> {
            if (!signals || !(edgePoint.getFirst() instanceof SignalBoundary signal)) {
                return stations != null && stations.test(offset, edgePoint);
            }
            var toward = edgePoint.getSecond().getSecond();
            if (scan != null && reason[0] != StopReason.NONE) return true;
            if (scan != null && scan.atDestination()) return false;
            boolean blocked = scan == null ? SignalControl.blocked(signal, toward, train)
                : scan.check(signal, toward, clear);
            if (blocked && reason[0] == StopReason.NONE) reason[0] = StopReason.SIGNAL;
            return blocked;
        }, scout.ignoreTurns(), portal -> {
            if (reason[0] == StopReason.NONE) {
                reason[0] = StopReason.PORTAL;
            }
            return true;
        });
        if (reason[0] != StopReason.NONE) {
            return reason[0];
        }
        // Create 只在有多个可行出口时调用选择器，拆除道岔后还要核对唯一剩余的出口。
        if (distance > 0 && startEdge != scout.edge && !route.exits().isEmpty()
            && !route.matches(scout.node1, scout.node2)) return StopReason.JUNCTION;
        if (!Double.isFinite(travelled) || !Double.isFinite(scout.position)
            || Math.abs(distance) > EPSILON && startEdge == scout.edge && startPosition == scout.position)
            return StopReason.NO_TRACK;
        return scout.blocked || Math.abs(travelled - distance) > EPSILON ? StopReason.TRACK_END : StopReason.NONE;
    }

    private static void change(Train train, JourneyState journey, Phase next, long now) {
        if (next != journey.phase()) {
            journey.enterPhase(next, now);
            TrainRuntime.changed(train, TrainChange.NAVIGATION);
            Create.RAILWAYS.markTracksDirty();
        }
    }

    private CallJourney() {}
}
