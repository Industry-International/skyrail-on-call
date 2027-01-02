package com.xkmxz.skyrail_on_call.server.train.journey;

import static com.xkmxz.skyrail_on_call.server.train.runtime.TrainRuntime.components;

import com.simibubi.create.Create;
import com.simibubi.create.content.trains.entity.Train;
import com.simibubi.create.content.trains.entity.TravellingPoint;
import com.simibubi.create.content.trains.graph.EdgePointType;
import com.simibubi.create.content.trains.station.GlobalStation;
import com.xkmxz.skyrail_on_call.config.Config;
import com.xkmxz.skyrail_on_call.server.callsign.StationBindings;
import com.xkmxz.skyrail_on_call.server.train.component.DrivingComponents;
import com.xkmxz.skyrail_on_call.server.train.driving.DriverCruise;
import com.xkmxz.skyrail_on_call.server.train.lifecycle.TemporaryTrains;
import com.xkmxz.skyrail_on_call.server.train.lifecycle.TrainPlacement.TrackAnchor;
import com.xkmxz.skyrail_on_call.server.train.motion.ConstraintSource;
import com.xkmxz.skyrail_on_call.server.train.motion.MotionResolver;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainActivity;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainIdentity;
import com.xkmxz.skyrail_on_call.server.train.safety.TrainBodyGrid;
import com.xkmxz.skyrail_on_call.server.train.signal.SignalControl;
import com.xkmxz.skyrail_on_call.train.state.JourneyState.Phase;
import com.xkmxz.skyrail_on_call.train.template.StationNameGroup.StationName;
import java.util.Objects;
import java.util.UUID;
import javax.annotation.Nullable;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

public final class StationStops {
    private static final double SAME_PLATFORM = 2.0;
    private static final int DOCK_RETRY_TICKS = 40;
    private static final String TEXT = "skyrail_on_call.station.";

    public record Stop(Vec3 position, Component name, @Nullable StationName localized, double distance,
                @Nullable GlobalStation platform) {
        Stop(Vec3 position, Component name, @Nullable StationName localized, double distance) {
            this(position, name, localized, distance, null);
        }

        public Stop(Vec3 position, Component name, double distance) {
            this(position, name, null, distance);
        }

        Stop atDistance(double distance) {
            return new Stop(position, name, localized, distance, platform);
        }

        public Component displayName() {
            return localized == null ? name : localized.component(net.minecraft.core.RegistryAccess.EMPTY);
        }
    }

    private final UUID claimant;
    private int seconds;
    private boolean skip;
    private boolean reverse;
    private boolean skipNext;
    private boolean running;
    private Stop bypassed;
    private int bypassDirection;
    private Stop upcoming;
    private Stop holding;
    private int dockFailures;
    private long departure;
    private int direction;

    private StationStops(UUID claimant) {
        this.claimant = claimant;
    }

    public static StationStops of(Train train) {
        UUID owner = TemporaryTrains.data(train).skyrail$claimant();
        return components().driving.updateStops(train, (key, value) -> value == null || !Objects.equals(value.claimant, owner)
            ? new StationStops(owner) : value);
    }

    public static boolean canRide(ServerPlayer player, Train train) {
        return player.isAlive() && !player.isSpectator() && TrainIdentity.isCurrentManaged(train)
            && (DriverCruise.isDriving(player, train) || TemporaryTrains.playerTrain(player) == train);
    }

    public static boolean canConfigure(ServerPlayer player, Train train) {
        if (!canRide(player, train)) {
            return false;
        }
        UUID owner = TemporaryTrains.data(train).skyrail$claimant();
        return owner == null ? DriverCruise.allowsPassengerInput(player, train)
            : owner.equals(player.getUUID()) || player.hasPermissions(2);
    }

    public static int seconds(Train train) {
        var state = of(train);
        int value = state.claimant == null ? state.seconds : TemporaryTrains.data(train).skyrail$stationStopSeconds();
        return value > 0 ? value : Config.stationStopSeconds();
    }

    public static boolean skips(Train train) {
        var state = of(train);
        return state.claimant == null ? state.skip : TemporaryTrains.data(train).skyrail$skipStations();
    }

    public static boolean reverses(Train train) {
        var state = of(train);
        return state.claimant == null ? state.reverse : TemporaryTrains.data(train).skyrail$reverseCruise();
    }

    public static boolean configure(ServerPlayer player, Train train, int seconds, boolean skip, boolean reverse) {
        if (!canConfigure(player, train) || seconds < 1 || seconds > Config.MAX_STATION_STOP_SECONDS) {
            return false;
        }
        if (!DriverCruise.supportsDirection(train, reverse)) {
            player.displayClientMessage(Component.translatable(TEXT + "settings.direction_unavailable"), true);
            return false;
        }
        var state = of(train);
        if (state.claimant == null) {
            state.seconds = seconds;
            state.skip = skip;
            state.reverse = reverse;
        } else {
            TemporaryTrains.data(train).skyrail$cruisePreferences(seconds, skip, reverse);
            Create.RAILWAYS.markTracksDirty();
        }
        if (skip) {
            state.skipNext = false;
            if (state.holding != null) {
                state.depart();
            }
        }
        player.displayClientMessage(Component.translatable(TEXT + "saved"), true);
        return true;
    }

    public static void skip(ServerPlayer player, Train train) {
        var state = of(train);
        if (!canRide(player, train) || !DriverCruise.allowsPassengerInput(player, train)
            || !TrainActivity.isCruising(train)) {
            return;
        }
        if (state.holding != null) {
            state.depart();
            player.displayClientMessage(Component.translatable(TEXT + "depart"), true);
        } else if (!skips(train)) {
            state.skipNext = true;
            player.displayClientMessage(Component.translatable(TEXT + "skip_next"), true);
        }
    }

    boolean waiting(Train train, ServerLevel level, int direction, Vec3 front) {
        boolean changedDirection = running && this.direction != direction;
        if (changedDirection) {
            if (holding != null) {
                bypass(holding);
            }
            cancelStop();
        }
        this.direction = direction;
        running = true;
        if (bypassed != null) {
            double distance = bypassed.position().distanceToSqr(front);
            if (distance > 16 || bypassDirection != direction && distance > SAME_PLATFORM * SAME_PLATFORM) {
                bypassed = null;
            } else {
                bypassDirection = direction;
            }
        }
        if (holding == null) {
            return false;
        }
        if (holding.platform() != null && (!StationBindings.get(level).bound(holding.platform())
            || !ensureDocked(train, holding.platform()))) {
            releasePlatform(train, holding.platform().id);
            dockFailures = DOCK_RETRY_TICKS;
            return false;
        }
        if (skips(train) || level.getGameTime() >= departure) {
            depart();
            return false;
        }
        return true;
    }

    public boolean willStop() {
        return !skipNext;
    }

    public boolean accepts(Vec3 position) {
        return bypassed == null || bypassed.position().distanceToSqr(position) > SAME_PLATFORM * SAME_PLATFORM;
    }

    public static boolean headAligned(Train train, GlobalStation platform) {
        return platformAligned(train, platform, 1);
    }

    public static boolean platformAligned(Train train, GlobalStation platform, int direction) {
        if (platform == null || platform.edgeLocation == null || train.graph == null || train.derailed
            || train.carriages.isEmpty() || train.graph.getPoint(EdgePointType.STATION, platform.id) != platform) return false;
        if (direction < 0 && !train.doubleEnded) return false;
        var wheel = CallJourney.front(train, direction);
        if (wheel.edge == null || wheel.node1 == null || wheel.node2 == null) return false;
        var edge = direction > 0 ? wheel.edge
            : train.graph.getConnection(net.createmod.catnip.data.Couple.create(wheel.node2, wheel.node1));
        if (edge == null || edge.isInterDimensional()
            || !platform.edgeLocation.getFirst().equals(edge.node1.getLocation())
            || !platform.canApproachFrom(edge.node2)
            || train.graph.getConnectionsFrom(edge.node1).get(edge.node2) != edge) return false;
        double length = edge.getLength();
        if (length <= 0) return false;
        double target = platform.getLocationOn(edge);
        double position = direction > 0 ? wheel.position : length - wheel.position;
        if (position == target) return true;
        // 曲线的轨道参数与实际距离不同，两者都必须落在停车容差内。
        return Math.abs(position - target) <= 0.25
            && edge.getPosition(train.graph, position / length)
                .distanceToSqr(edge.getPosition(train.graph, target / length)) <= 0.25 * 0.25;
    }

    public static boolean parked(Train train, GlobalStation platform) {
        return train.speed == 0 && (headAligned(train, platform) || platformAligned(train, platform, -1));
    }

    @Nullable
    public static Train parkedAt(ServerLevel level, TrackAnchor anchor) {
        var target = anchor.point();
        var position = target.getPosition(anchor.graph());
        return TrainBodyGrid.bodies(null, level.dimension()).matchingTrain(position, train -> {
            if (!TrainActivity.onTrack(train) || train.graph != anchor.graph() || train.speed != 0
                || train.carriages.isEmpty()) return false;
            if (anchor.platform() != null) return parked(train, anchor.platform());
            return aligned(train, CallJourney.front(train, 1), target)
                || aligned(train, CallJourney.front(train, -1), target);
        });
    }

    private static boolean aligned(Train train, TravellingPoint wheel, TravellingPoint target) {
        if (wheel.edge == null) return false;
        double length = target.edge.getLength();
        double expected;
        if (wheel.edge == target.edge) expected = target.position;
        else if (wheel.node1 == target.node2 && wheel.node2 == target.node1
            && train.graph.getConnectionsFrom(wheel.node1).get(wheel.node2) == wheel.edge)
            expected = length - target.position;
        else return false;
        return Math.abs(wheel.position - expected) <= 0.25
            && wheel.edge.getPosition(train.graph, wheel.position / length)
                .distanceToSqr(target.edge.getPosition(train.graph, target.position / length)) <= 0.25 * 0.25;
    }

    public static boolean ensureDocked(Train train, GlobalStation platform) {
        return ensureDocked(train, platform, 1);
    }

    public static boolean ensureDocked(Train train, GlobalStation platform, int direction) {
        if (train.speed != 0 || !platformAligned(train, platform, direction) || train.navigation.destination != null) return false;
        if (platform.getPresentTrain() == train) return true;
        var nearest = platform.getNearestTrain();
        if (nearest != null && nearest != train) return false;
        if (train.currentStation != null && !platform.id.equals(train.currentStation)) return false;

        // 只补回双方的停靠记录，避免重复推进时刻表或触发邮件转运。
        platform.reserveFor(train);
        train.setCurrentStation(platform);
        Create.RAILWAYS.markTracksDirty();
        return platform.getPresentTrain() == train;
    }

    public static void releasePlatform(Train train, UUID platformId) {
        if (platformId.equals(train.currentStation)) {
            train.leaveStation();
            Create.RAILWAYS.markTracksDirty();
        }
        if (train.graph != null) {
            var platform = train.graph.getPoint(EdgePointType.STATION, platformId);
            if (platform != null) platform.cancelReservation(train);
        }
    }

    public static boolean arrive(Train train, GlobalStation platform) {
        return arrive(train, platform, 1);
    }

    public static boolean arrive(Train train, GlobalStation platform, int direction) {
        if (train.speed != 0 || !platformAligned(train, platform, direction)) return false;
        var present = platform.getPresentTrain();
        if (present != null) return present == train;
        if (train.navigation.destination != null) return false;
        double previousDistance = train.navigation.distanceToDestination;
        train.navigation.distanceToDestination = 0;
        platform.reserveFor(train);
        if (platform.getNearestTrain() != train) {
            train.navigation.distanceToDestination = previousDistance;
            return false;
        }
        if (train.currentStation != null && train.getCurrentStation() != platform) train.leaveStation();
        // 原版 arriveAt 会推进时刻表。手动接管期间只同步停靠状态。
        if (train.runtime.getSchedule() == null) {
            train.arriveAt(platform);
        } else {
            train.setCurrentStation(platform);
            train.reservedSignalBlocks.clear();
        }
        Create.RAILWAYS.markTracksDirty();
        return true;
    }

    double limit(Train train, ServerLevel level, Stop stop, double clearDistance) {
        // 最后一小步可能刚好越过站点事件，仍须在同一有向边复核车头。
        if (upcoming != null && upcoming.platform() != null && upcoming.distance() <= 0.02
            && !skips(train) && StationBindings.get(level).bound(upcoming.platform())
            && headAligned(train, upcoming.platform())) {
            stop = upcoming.atDistance(0);
        }
        if (stop == null || upcoming == null || stop.platform() != upcoming.platform()
            || stop.distance() > clearDistance || stop.distance() > 0.02 || skipNext) dockFailures = 0;
        upcoming = stop;
        if (stop == null || stop.distance() > clearDistance) {
            return Double.POSITIVE_INFINITY;
        }
        if (skipNext) {
            if (stop.distance() <= Math.max(0.12, Math.abs(train.speed) + 0.05)) {
                skipNext = false;
                bypass(stop);
                if (stop.platform() != null) upcoming = null;
            }
            return Double.POSITIVE_INFINITY;
        }
        if (stop.distance() > 0.02) {
            return stop.platform() == null ? stop.distance() : stop.distance() - 0.005;
        }
        if (stop.platform() != null) {
            // 站点紧邻轨道边界时，先走完进入目标边所需的最后一小段。
            if (stop.distance() > 0 && !headAligned(train, stop.platform())) return stop.distance();
            MotionResolver.park(train, ConstraintSource.STATION);
            if (!arrive(train, stop.platform())) {
                dockFailures++;
                return 0;
            }
            dockFailures = 0;
        }
        SignalControl.release(train);
        holding = stop;
        departure = level.getGameTime() + 20L * seconds(train);
        return 0;
    }

    boolean consumeDockFailure(Train train, ServerLevel level) {
        if (dockFailures < DOCK_RETRY_TICKS) return false;
        var message = Component.translatable(TEXT + (holding == null ? "dock_failed" : "dock_lost"));
        for (var player : level.players()) {
            if (DriverCruise.isDriving(player, train) || TemporaryTrains.playerTrain(player) == train) {
                player.displayClientMessage(message, false);
            }
        }
        cancelStop();
        SignalControl.release(train);
        MotionResolver.park(train, ConstraintSource.STATION);
        return true;
    }

    public void leaveOrigin(Vec3 position, int direction) {
        this.direction = direction;
        bypass(new Stop(position, Component.empty(), 0));
    }

    private void bypass(Stop stop) {
        bypassed = stop.atDistance(0);
        bypassDirection = direction;
    }

    private void depart() {
        bypass(holding);
        holding = null;
        upcoming = null;
    }

    private void cancelStop() {
        dockFailures = 0;
        holding = null;
        upcoming = null;
        skipNext = false;
    }

    public static void tick(DrivingComponents driving) {
        driving.removeStops((train, state) -> {
            int gear = DriverCruise.gear(train);
            if (gear < 0) return true;
            var journey = TemporaryTrains.data(train).skyrail$journey();
            if (state.claimant == null && driving.session(train) == null
                && (journey == null || journey.phase() == Phase.EMPTY || journey.phase() == Phase.MANUAL)
                && !TemporaryTrains.hasPassengers(train)) return true;
            if (!TrainActivity.isCruising(gear, journey)) {
                state.cancelStop();
                state.running = false;
            }
            return false;
        });
    }

    public static Component status(Train train, long now) {
        var state = components().driving.stops(train);
        if (state == null || !state.running) return null;
        var data = TemporaryTrains.data(train);
        if (!Objects.equals(state.claimant, data.skyrail$claimant())) return null;
        if (state.holding != null) {
            return Component.translatable(TEXT + "holding", state.holding.displayName(),
                Math.max(0, (state.departure - now + 19) / 20));
        }
        if (state.claimant == null ? state.skip : data.skyrail$skipStations()) {
            return Component.translatable(TEXT + "continuous");
        }
        if (state.skipNext) {
            return Component.translatable(TEXT + "skip_next");
        }
        return state.upcoming == null ? null
            : Component.translatable(TEXT + "approach", state.upcoming.displayName());
    }
}
