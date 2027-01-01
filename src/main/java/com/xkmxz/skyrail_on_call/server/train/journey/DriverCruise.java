package com.xkmxz.skyrail_on_call.server.train.journey;

import static com.xkmxz.skyrail_on_call.server.train.runtime.TrainRuntime.components;

import com.simibubi.create.Create;
import com.simibubi.create.content.contraptions.actors.trainControls.ControlsBlock;
import com.simibubi.create.content.trains.entity.CarriageContraptionEntity;
import com.simibubi.create.content.trains.entity.Train;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainTickContext;
import com.xkmxz.skyrail_on_call.config.Config;
import com.xkmxz.skyrail_on_call.server.train.journey.CallJourney.StopReason;
import com.xkmxz.skyrail_on_call.server.train.lifecycle.TemporaryTrains;
import java.util.Collection;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;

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

    record Cruise(int cabForward, int gear, UUID claimant) {}

    static final class Session {
        final CarriageContraptionEntity entity;
        final BlockPos controls;
        final UUID driver;
        final UUID claimant;
        final int direction;
        StopReason reason = StopReason.NONE;
        Component lastMessage;
        int nextMessage;
        int unavailableUntil;

        Session(CarriageContraptionEntity entity, BlockPos controls, UUID driver, UUID claimant, int direction) {
            this.entity = entity;
            this.controls = controls.immutable();
            this.driver = driver;
            this.claimant = claimant;
            this.direction = direction;
        }

        @SuppressWarnings("resource")
        boolean isDriver(ServerPlayer player) {
            return player != null && player.isAlive() && !player.isSpectator() && player.level() == entity.level()
                && driver.equals(player.getUUID()) && entity.isAlive()
                && entity.getControllingPlayer().filter(driver::equals).isPresent()
                && entity.canInteractWithBlock(player, controls, 8);
        }
    }

    public static void start(CarriageContraptionEntity entity, BlockPos controls, ServerPlayer driver) {
        if (entity.getCarriage() == null || entity.getContraption() == null) {
            return;
        }
        Train train = entity.getCarriage().train;
        var data = TemporaryTrains.data(train);
        if (data.skyrail$claimant() == null && !TemporaryTrains.isTemporary(data)) {
            return;
        }
        var block = entity.getContraption().getBlocks().get(controls);
        if (block == null || !(block.state().getBlock() instanceof ControlsBlock)) {
            return;
        }
        int direction = block.state().getValue(ControlsBlock.FACING) == entity.getInitialOrientation().getCounterClockWise()
            ? 1 : -1;
        components().sessions.put(train, new Session(entity, controls, driver.getUUID(), data.skyrail$claimant(), direction));
    }

    static void input(ServerPlayer player, int entityId, int gearChange) {
        //noinspection resource
        if (gearChange < -1 || gearChange > 1
            || !(player.serverLevel().getEntity(entityId) instanceof CarriageContraptionEntity entity)
            || entity.getCarriage() == null) {
            return;
        }
        Train train = entity.getCarriage().train;
        Session session = components().sessions.get(train);
        if (session == null || session.entity != entity || !session.isDriver(player) || !isCurrent(train, session)) {
            return;
        }
        Cruise cruise = components().cruises.get(train);
        if (gearChange == 0) {
            if (cruise != null) {
                end(train);
            } else if (!train.derailed && train.graph != null
                && supportsDirection(train, StationStops.reverses(train))) {
                components().cruises.put(train, new Cruise(session.direction, START_GEAR, session.claimant));
            } else {
                session.unavailableUntil = player.server.getTickCount() + 40;
            }
        } else if (cruise != null) {
            components().cruises.put(train, new Cruise(cruise.cabForward(), Math.clamp(cruise.gear() + gearChange, 1, GEARS),
                cruise.claimant()));
        }
    }

    public static boolean handleControls(CarriageContraptionEntity entity, BlockPos controls,
                                         Collection<Integer> keys, ServerPlayer player) {
        if (entity.getCarriage() == null) {
            return false;
        }
        Train train = entity.getCarriage().train;
        Session session = components().sessions.get(train);
        if (session == null || !components().cruises.containsKey(train) || !isCurrent(train, session)
            || session.entity != entity || !session.controls.equals(controls)
            || !session.isDriver(player)) {
            return false;
        }
        if (keys.contains(LEAVE_CONTROLS)) {
            // Create checks the leave key before applying any driving input.
            return false;
        }
        if (keys.contains(FORWARD) || keys.contains(BACKWARD) || keys.contains(BRAKE)) {
            end(train);
            return false;
        }
        return true;
    }

    public static void tick(MinecraftServer server) {
        var driving = components();
        driving.sessions.entrySet().removeIf(entry -> !isCurrent(entry.getKey(), entry.getValue())
            || !entry.getValue().isDriver(server.getPlayerList().getPlayer(entry.getValue().driver)));
        var iterator = driving.cruises.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            Train train = entry.getKey();
            Cruise cruise = entry.getValue();
            Session session = driving.sessions.get(train);
            var data = TemporaryTrains.data(train);
            var journey = data.skyrail$journey();
            if (!isManaged(train) || !Objects.equals(cruise.claimant(), data.skyrail$claimant())
                || (cruise.claimant() == null && (session == null || (journey != null && journey.carriedPassenger()))
                    && !TemporaryTrains.hasPassengers(train))) {
                iterator.remove();
                releaseSpeed(train);
                continue;
            }
            int direction = StationStops.reverses(train) ? -cruise.cabForward() : cruise.cabForward();
            int movingDirection = train.speed * direction < 0 ? -direction : direction;
            var front = CallJourney.front(train, movingDirection);
            var level = front.node1 == null ? null : server.getLevel(front.node1.getLocation().getDimension());
            StopReason reason;
            if (level != null) {
                reason = CallJourney.driveFromCab(train, level, direction, speedLimit(cruise.gear()));
            } else {
                CallJourney.drive(train, 0);
                reason = StopReason.NO_TRACK;
            }
            if (reason == StopReason.DOCK_FAILED) {
                iterator.remove();
                releaseSpeed(train);
            }
            if (session != null) {
                session.reason = reason;
            }
        }
    }

    public static void finishTick(TrainTickContext context) {
        var driving = components();
        // 服务端的生命周期由 Minecraft 管理。
        //noinspection AutoCloseableResource
        var server = context.server();
        int now = context.tick();
        SignalControl.finishTick();
        StationStops.tick(driving.sessions.keySet());
        if (now % Config.Performance.PASSENGER_STATUS.get() == 0) {
            for (var player : context.passengerCandidates()) {
                Train train = TemporaryTrains.playerTrain(player);
                if (train == null || server.getPlayerList().getPlayer(player.getUUID()) != player
                    || isDriving(player, train)) continue;
                //noinspection resource
                Component status = TrainStatus.passengerMessage(train, player.serverLevel().getGameTime());
                if (status != null) {
                    player.displayClientMessage(status, true);
                }
            }
        }
        driving.sessions.forEach((train, session) -> showMode(server.getPlayerList().getPlayer(session.driver), session,
            gear(train), now));
    }

    public static int gear(Train train) {
        if (train == null || !isManaged(train)) {
            return -1;
        }
        Cruise cruise = components().cruises.get(train);
        return cruise == null ? 0 : cruise.gear();
    }

    static boolean isDriving(ServerPlayer player, Train train) {
        Session session = components().sessions.get(train);
        return session != null && isCurrent(train, session) && session.isDriver(player);
    }

    static boolean supportsDirection(Train train, boolean reverse) {
        if (train.doubleEnded) {
            return true;
        }
        Cruise cruise = components().cruises.get(train);
        Session session = components().sessions.get(train);
        int cabForward = cruise != null ? cruise.cabForward() : session == null ? 1 : session.direction;
        return reverse ? cabForward < 0 : cabForward > 0;
    }

    static boolean allowsPassengerInput(ServerPlayer player, Train train) {
        Session session = components().sessions.get(train);
        return session == null || !session.isDriver(player.server.getPlayerList().getPlayer(session.driver))
            || session.isDriver(player);
    }

    static Train inputTrain(ServerPlayer player, int entityId) {
        //noinspection resource
        if (player.serverLevel().getEntity(entityId) instanceof CarriageContraptionEntity entity
            && entity.getCarriage() != null && StationStops.canRide(player, entity.getCarriage().train)
            && (entity == player.getVehicle() || isDriving(player, entity.getCarriage().train))) {
            return entity.getCarriage().train;
        }
        return null;
    }

    static boolean isManaged(Train train) {
        var data = TemporaryTrains.data(train);
        return !train.invalid && Create.RAILWAYS.trains.get(train.id) == train
            && (data.skyrail$claimant() != null || TemporaryTrains.isTemporary(data));
    }

    private static double speedLimit(int gear) {
        return Config.maxCruiseSpeed() * gear / GEARS;
    }

    private static boolean isCurrent(Train train, Session session) {
        return isManaged(train) && session.entity.getCarriage() != null
            && session.entity.getCarriage().train == train
            && Objects.equals(session.claimant, TemporaryTrains.data(train).skyrail$claimant());
    }

    private static void showMode(ServerPlayer driver, Session session, int gear, int now) {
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
        if (!message.equals(session.lastMessage) || now >= session.nextMessage) {
            driver.displayClientMessage(message, true);
            session.lastMessage = message;
            session.nextMessage = now + 20;
        }
    }

    static void end(Train train) {
        components().cruises.remove(train);
        releaseSpeed(train);
    }

    private static void releaseSpeed(Train train) {
        SignalControl.release(train);
        train.targetSpeed = 0;
        train.manualTick = false;
    }

    public static void reset(@SuppressWarnings("unused") ServerStoppedEvent event) {
        components().sessions.clear();
        components().cruises.clear();
        StationStops.reset();
    }

    private DriverCruise() {}
}
