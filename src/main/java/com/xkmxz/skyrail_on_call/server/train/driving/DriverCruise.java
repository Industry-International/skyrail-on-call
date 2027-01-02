package com.xkmxz.skyrail_on_call.server.train.driving;

import static com.xkmxz.skyrail_on_call.server.train.runtime.TrainRuntime.components;

import com.xkmxz.skyrail_on_call.server.train.runtime.TrainPhase;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainRuntime;
import com.simibubi.create.content.contraptions.actors.trainControls.ControlsBlock;
import com.simibubi.create.content.trains.entity.CarriageContraptionEntity;
import com.simibubi.create.content.trains.entity.Train;
import com.xkmxz.skyrail_on_call.config.Config;
import com.xkmxz.skyrail_on_call.server.train.component.DrivingComponents.Cruise;
import com.xkmxz.skyrail_on_call.server.train.component.DrivingComponents;
import com.xkmxz.skyrail_on_call.server.train.journey.CallJourney.StopReason;
import com.xkmxz.skyrail_on_call.server.train.journey.CallJourney;
import com.xkmxz.skyrail_on_call.server.train.journey.StationStops;
import com.xkmxz.skyrail_on_call.server.train.lifecycle.TemporaryTrains;
import com.xkmxz.skyrail_on_call.server.train.motion.ConstraintSource;
import com.xkmxz.skyrail_on_call.server.train.motion.MotionResolver;
import com.xkmxz.skyrail_on_call.server.train.motion.MotionSource;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainIdentity;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainStatus;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainTickContext;
import com.xkmxz.skyrail_on_call.server.train.signal.SignalControl;
import java.util.Collection;
import java.util.Locale;
import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

public final class DriverCruise {
    private static final int GEARS = 5;
    private static final int START_GEAR = 1;
    // Create's ControlsUtil orders these as forward, backward, left, right, jump and sneak.
    private static final int FORWARD = 0;
    private static final int BACKWARD = 1;
    private static final int BRAKE = 4;
    private static final int LEAVE_CONTROLS = 5;
    private static final String KEY = "key.skyrail_on_call.cruise";
    private static final String MESSAGE = "skyrail_on_call.cruise.";

    public static void start(CarriageContraptionEntity entity, BlockPos controls, ServerPlayer driver) {
        if (entity.getCarriage() == null || entity.getContraption() == null) {
            return;
        }
        Train train = entity.getCarriage().train;
        var data = TemporaryTrains.data(train);
        if (!TrainIdentity.from(data).isManaged()) {
            return;
        }
        var block = entity.getContraption().getBlocks().get(controls);
        if (block == null || !(block.state().getBlock() instanceof ControlsBlock)) {
            return;
        }
        int direction = block.state().getValue(ControlsBlock.FACING) == entity.getInitialOrientation().getCounterClockWise()
            ? 1 : -1;
        components().driving.startSession(train, new DriverSession(entity, controls, driver.getUUID(), data.skyrail$claimant(), direction));
    }

    public static void input(ServerPlayer player, int entityId, int gearChange) {
        //noinspection resource
        if (gearChange < -1 || gearChange > 1
            || !(player.serverLevel().getEntity(entityId) instanceof CarriageContraptionEntity entity)
            || entity.getCarriage() == null) {
            return;
        }
        Train train = entity.getCarriage().train;
        DriverSession session = components().driving.session(train);
        if (session == null || session.entity != entity || !session.isDriver(player) || !isCurrent(train, session)) {
            return;
        }
        Cruise cruise = components().driving.cruise(train);
        if (gearChange == 0) {
            if (cruise != null) {
                end(train);
            } else if (session.heldCallStop == null && !train.derailed && train.graph != null
                && supportsDirection(train, StationStops.reverses(train))) {
                components().driving.setCruise(train, new Cruise(session.direction, START_GEAR, session.claimant));
            } else {
                session.unavailableUntil = player.server.getTickCount() + 40;
            }
        } else if (cruise != null) {
            components().driving.setCruise(train, new Cruise(cruise.cabForward(), Math.clamp(cruise.gear() + gearChange, 1, GEARS),
                cruise.claimant()));
        }
    }

    public static boolean handleControls(CarriageContraptionEntity entity, BlockPos controls,
                                         Collection<Integer> keys, ServerPlayer player) {
        if (entity.getCarriage() == null) {
            return false;
        }
        Train train = entity.getCarriage().train;
        var driving = components().driving;
        DriverSession session = driving.session(train);
        if (session == null || !isCurrent(train, session)
            || session.entity != entity || !session.controls.equals(controls)
            || !session.isDriver(player)) {
            return false;
        }
        if (keys.contains(LEAVE_CONTROLS)) {
            // Create checks the leave key before applying any driving input.
            return false;
        }
        if (session.heldCallStop != null) {
            if (keys.contains(BRAKE)) {
                MotionResolver.park(train, ConstraintSource.STATION);
                return true;
            }
            session.heldCallStop = null;
        }
        if (driving.cruise(train) == null) return false;
        if (keys.contains(FORWARD) || keys.contains(BACKWARD) || keys.contains(BRAKE)) {
            end(train);
            return false;
        }
        return true;
    }

    public static void arrivedAtCallStop(Train train, Component name) {
        var session = components().driving.session(train);
        if (session == null) return;
        session.heldCallStop = name;
        MotionResolver.park(train, ConstraintSource.STATION);
    }

    public static void tick(MinecraftServer server, DrivingComponents driving) {
        TrainRuntime.expect(TrainPhase.DRIVING);
        driving.removeSessions((train, session) -> !isCurrent(train, session)
            || !session.isDriver(server.getPlayerList().getPlayer(session.driver)));
        driving.removeCruises((train, cruise) -> {
            DriverSession session = driving.session(train);
            var data = TemporaryTrains.data(train);
            var journey = data.skyrail$journey();
            if (!TrainIdentity.isCurrentManaged(train) || !Objects.equals(cruise.claimant(), data.skyrail$claimant())
                || (cruise.claimant() == null && (session == null || (journey != null && journey.carriedPassenger()))
                    && !TemporaryTrains.hasPassengers(train))) {
                return true;
            }
            if (MotionResolver.rejects(train, MotionSource.CRUISE)) return false;
            int direction = StationStops.reverses(train) ? -cruise.cabForward() : cruise.cabForward();
            int movingDirection = train.speed * direction < 0 ? -direction : direction;
            var front = CallJourney.front(train, movingDirection);
            var level = front.node1 == null ? null : server.getLevel(front.node1.getLocation().getDimension());
            StopReason reason;
            if (level != null) {
                reason = CallJourney.driveFromCab(train, level, direction, speedLimit(cruise.gear()));
            } else {
                MotionResolver.park(train, ConstraintSource.TRACK);
                reason = StopReason.NO_TRACK;
            }
            if (session != null) {
                session.reason = reason;
            }
            return reason == StopReason.DOCK_FAILED;
        }, DriverCruise::releaseSpeed);
    }

    public static void finishTick(TrainTickContext context, DrivingComponents driving) {
        var players = context.playerList();
        int now = context.tick();
        if (now % Config.Performance.PASSENGER_STATUS.get() == 0) {
            for (var player : context.passengerCandidates()) {
                Train train = TemporaryTrains.playerTrain(player);
                if (train == null || players.getPlayer(player.getUUID()) != player
                    || isDriving(player, train)) continue;
                //noinspection resource
                Component status = TrainStatus.passengerMessage(train, player.serverLevel().getGameTime());
                if (status != null) {
                    player.displayClientMessage(status, true);
                }
            }
        }
        driving.forEachSession((train, session) -> showMode(players.getPlayer(session.driver), session,
            gear(train), now));
    }

    public static int gear(Train train) {
        if (train == null || !TrainIdentity.isCurrentManaged(train)) {
            return -1;
        }
        Cruise cruise = components().driving.cruise(train);
        return cruise == null ? 0 : cruise.gear();
    }

    public static boolean isDriving(ServerPlayer player, Train train) {
        DriverSession session = components().driving.session(train);
        return session != null && isCurrent(train, session) && session.isDriver(player);
    }

    public static boolean supportsDirection(Train train, boolean reverse) {
        if (train.doubleEnded) {
            return true;
        }
        Cruise cruise = components().driving.cruise(train);
        DriverSession session = components().driving.session(train);
        int cabForward = cruise != null ? cruise.cabForward() : session == null ? 1 : session.direction;
        return reverse ? cabForward < 0 : cabForward > 0;
    }

    public static boolean allowsPassengerInput(ServerPlayer player, Train train) {
        DriverSession session = components().driving.session(train);
        return session == null || !session.isDriver(player.server.getPlayerList().getPlayer(session.driver))
            || session.isDriver(player);
    }

    public static Train inputTrain(ServerPlayer player, int entityId) {
        //noinspection resource
        if (player.serverLevel().getEntity(entityId) instanceof CarriageContraptionEntity entity
            && entity.getCarriage() != null && StationStops.canRide(player, entity.getCarriage().train)
            && (entity == player.getVehicle() || isDriving(player, entity.getCarriage().train))) {
            return entity.getCarriage().train;
        }
        return null;
    }

    private static double speedLimit(int gear) {
        return Config.maxCruiseSpeed() * gear / GEARS;
    }

    private static boolean isCurrent(Train train, DriverSession session) {
        return TrainIdentity.isCurrentManaged(train) && session.entity.getCarriage() != null
            && session.entity.getCarriage().train == train
            && Objects.equals(session.claimant, TemporaryTrains.data(train).skyrail$claimant());
    }

    private static void showMode(ServerPlayer driver, DriverSession session, int gear, int now) {
        if (session.heldCallStop != null) {
            showMessage(driver, session, Component.translatable("create.train.arrived_at", session.heldCallStop), now);
            return;
        }
        Component key = Component.keybind(KEY);
        var message = gear == 0
            ? Component.translatable(MESSAGE + (now < session.unavailableUntil ? "unavailable" : "manual"), key)
            : Component.translatable(MESSAGE + "active", gear, Math.round(speedLimit(gear) * 200) / 10.0, key);
        if (gear > 0 && session.reason != StopReason.NONE) {
            var detail = session.reason == StopReason.SIGNAL ? TrainStatus.waitReason(session.entity.getCarriage().train) : null;
            message.append(" · ").append(detail != null ? detail
                : Component.translatable(MESSAGE + session.reason.name().toLowerCase(Locale.ROOT)));
        }
        //noinspection resource
        Component station = gear > 0 ? TrainStatus.passengerMessage(session.entity.getCarriage().train,
            driver.serverLevel().getGameTime()) : null;
        if (station != null) {
            message.append(" ? ").append(station);
        }
        showMessage(driver, session, message, now);
    }

    private static void showMessage(ServerPlayer driver, DriverSession session, Component message, int now) {
        if (!message.equals(session.lastMessage) || now >= session.nextMessage) {
            driver.displayClientMessage(message, true);
            session.lastMessage = message;
            session.nextMessage = now + 20;
        }
    }

    public static void end(Train train) {
        components().driving.endCruise(train);
        releaseSpeed(train);
    }

    private static void releaseSpeed(Train train) {
        SignalControl.release(train);
        MotionResolver.release(train);
    }

    private DriverCruise() {}
}
