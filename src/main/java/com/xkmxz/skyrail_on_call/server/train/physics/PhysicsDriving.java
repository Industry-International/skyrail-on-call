package com.xkmxz.skyrail_on_call.server.train.physics;

import static com.xkmxz.skyrail_on_call.server.train.network.PhysicsDrivePayload.*;
import static com.xkmxz.skyrail_on_call.server.train.physics.PhysicsSession.FULL;
import static com.xkmxz.skyrail_on_call.server.train.physics.PhysicsSession.GEARS;

import com.crystaelix.simurail.config.SimurailConfig;
import com.crystaelix.simurail.content.bogey.PhysicsBogeyBlockEntity;
import com.simibubi.create.infrastructure.config.AllConfigs;
import com.xkmxz.skyrail_on_call.config.Config;
import com.xkmxz.skyrail_on_call.server.menu.TrainSettingsMenu;
import com.xkmxz.skyrail_on_call.server.train.lifecycle.PhysicsTrainIdentity;
import com.xkmxz.skyrail_on_call.server.train.network.PhysicsDrivePayload;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainPhase;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainRuntime;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import org.joml.Vector3d;

// Loaded only when Simurail and Sable are installed.
public final class PhysicsDriving {
    private static final int COAST_BRAKE = 3;
    private static PhysicsDrivingComponents physics() {
        return TrainRuntime.components().physics;
    }

    public static String use(ServerPlayer player, BlockPos console, Direction forward) {
        var level = player.serverLevel();
        var vehicle = PhysicsTrainIdentity.find(level, console);
        if (vehicle == null) return "skyrail_on_call.physics_console.unrecognized";
        var current = physics().drivers.get(player.getUUID());
        if (current != null && current.vehicle == vehicle && current.console.equals(console)) {
            release(player.getUUID(), player);
            return "skyrail_on_call.physics_console.released";
        }
        if (physics().drivers.values().stream().anyMatch(session -> session.vehicle == vehicle)) {
            return "skyrail_on_call.physics_console.occupied";
        }
        var bogeys = vehicle.getPlot().getLoadedChunks().stream()
            .flatMap(holder -> holder.getChunk().getBlockEntities().values().stream())
            .filter(PhysicsBogeyBlockEntity.class::isInstance)
            .map(PhysicsBogeyBlockEntity.class::cast)
            .filter(bogey -> !bogey.isRemoved() && bogey.getFacing().getAxis() == forward.getAxis()).toList();
        if (bogeys.stream().noneMatch(bogey -> !bogey.isUnpowered() && bogey.getOptions().enabled
            && bogey.getOptions().getStress() != 0)) {
            return "skyrail_on_call.physics_console.no_bogey";
        }
        var session = new PhysicsSession(physics(), vehicle, console, forward, bogeys);
        if (!session.valid(player)) return "skyrail_on_call.physics_console.unrecognized";
        if (current != null) release(player.getUUID(), player);
        var stopping = physics().stopping.remove(vehicle);
        if (stopping != null) stopping.clearOverrides();
        physics().drivers.put(player.getUUID(), session);
        session.sync(player);
        return null;
    }

    public static void input(ServerPlayer player, PhysicsDrivePayload payload) {
        var session = physics().drivers.get(player.getUUID());
        if (session == null || session.id != payload.session() || !session.valid(player)) return;
        int action = payload.action();
        if (action >= 0 && action <= MOVEMENT_MASK) {
            //noinspection resource
            session.lastInput = player.serverLevel().getGameTime();
            session.keys = action;
            if (session.gear > 0 && (action & (FORWARD | BACKWARD | BRAKE)) != 0) setGear(player, session, 0);
            return;
        }
        switch (action) {
            case LEAVE -> release(player.getUUID(), player);
            case TOGGLE_CRUISE -> setGear(player, session, session.gear == 0 ? 1 : 0);
            case GEAR_UP, GEAR_DOWN -> {
                if (session.gear > 0) setGear(player, session,
                    Math.clamp(session.gear + (action == GEAR_UP ? 1 : -1), 1, GEARS));
            }
            case SKIP_STATION -> {
                if (session.gear > 0) session.stations.skip(player);
            }
            case OPEN_SETTINGS -> TrainSettingsMenu.openPhysics(player, session.id, session.stations.seconds(),
                session.stations.skipAll, session.stations.reverse);
            default -> { }
        }
    }

    public static boolean canConfigure(ServerPlayer player, int sessionId) {
        var session = physics().drivers.get(player.getUUID());
        return session != null && session.id == sessionId && session.valid(player);
    }

    public static boolean configure(ServerPlayer player, int sessionId, int seconds, boolean skip, boolean reverse) {
        if (!canConfigure(player, sessionId) || seconds < 1 || seconds > Config.MAX_STATION_STOP_SECONDS) return false;
        var session = physics().drivers.get(player.getUUID());
        if (session.stations.reverse != reverse) session.cruise.reset();
        session.stations.configure(seconds, skip, reverse);
        player.displayClientMessage(Component.translatable("skyrail_on_call.station.saved"), true);
        return true;
    }

    private static void setGear(ServerPlayer player, PhysicsSession session, int gear) {
        if (session.gear == gear) return;
        session.cruise.reset();
        if (gear == 0) session.stations.end();
        session.gear = gear;
        session.sync(player);
    }

    public static void logout(ServerPlayer player, PhysicsDrivingComponents state) {
        var session = state.drivers.remove(player.getUUID());
        if (session != null) stop(state, session, null);
    }

    public static void shutdown(PhysicsDrivingComponents state) {
        state.drivers.values().forEach(PhysicsSession::clearOverrides);
        state.stopping.values().forEach(PhysicsSession::clearOverrides);
        state.drivers.clear();
        state.stopping.clear();
        state.virtualRpm.clear();
        state.preferences.clear();
    }

    public static void tick(MinecraftServer server, PhysicsDrivingComponents state) {
        TrainRuntime.expect(TrainPhase.PHYSICS);
        var iterator = state.drivers.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            var session = entry.getValue();
            var player = server.getPlayerList().getPlayer(entry.getKey());
            if (!session.valid(player) || session.vehicle.getLevel().getGameTime() - session.lastInput > 20) {
                stop(state, session, player);
                iterator.remove();
            } else {
                drive(session, player);
            }
        }
        state.stopping.values().removeIf(session -> {
            //noinspection UnstableApiUsage
            if (session.vehicle.isRemoved() || session.vehicle.latestLinearVelocity.lengthSquared() < 0.01
                || session.vehicle.getLevel().getGameTime() >= session.stopUntil) {
                session.clearOverrides();
                return true;
            }
            session.apply(0, 0, FULL, 0, 0);
            return false;
        });
    }

    private static void drive(PhysicsSession session, ServerPlayer player) {
        int keys = session.keys;
        int steer = axis(keys, LEFT, RIGHT);
        int drive = axis(keys, FORWARD, BACKWARD);
        boolean braking = (keys & BRAKE) != 0;
        //noinspection UnstableApiUsage
        double speed = session.vehicle.latestLinearVelocity.length();
        double configuredMaximum = Config.maxPhysicsCruiseSpeed();
        double target;
        var movement = session.vehicle.logicalPose().orientation()
            .transform(new Vector3d(session.forward.getStepX(), 0, session.forward.getStepZ()));
        if (session.gear > 0) {
            drive = session.stations.reverse ? -1 : 1;
            double requested = session.cruiseTarget(configuredMaximum);
            var bogey = session.bogeys.stream().max(java.util.Comparator.comparingInt(candidate -> {
                var pos = candidate.getBlockPos();
                return driveProjection(session, pos);
            })).orElseThrow();
            target = session.stations.limit(player, session.vehicle, bogey, drive, session.forward, movement, speed,
                requested);
        } else {
            target = drive == 0 ? 0 : manualSpeedLimit(session.bogeys, configuredMaximum);
        }
        if (drive != 0) {
            //noinspection UnstableApiUsage
            braking |= target <= 0 || speed > target + 0.15
                || session.vehicle.latestLinearVelocity.dot(movement) * drive < -0.2;
        }
        var physics = SimurailConfig.server().physics;
        double speedPerRpm = physics.axleTargetSpeedFactor.get();
        double mass = session.vehicle.getMassTracker().getMass();
        float rpm;
        if (braking || speedPerRpm <= 0) {
            session.cruise.reset();
            rpm = 0;
        } else if (session.gear > 0) {
            // 满油门下每个动力转向架有两根轴，统一用虚拟转速调节牵引力。
            double stress = 0;
            for (var bogey : session.bogeys) {
                if (!bogey.isUnpowered() && bogey.getOptions().enabled && bogey.hasTrack()) {
                    stress += 2 * Math.abs(bogey.getOptions().getStress());
                }
            }
            rpm = session.cruise.update(target, speed, mass, stress * physics.axleDriveForceFactor.get(), speedPerRpm);
        } else {
            rpm = (float) Math.min(256, target / speedPerRpm);
        }
        int brake = braking ? FULL : drive == 0 ? COAST_BRAKE : 0;
        int appliedStrength = rpm > 0 ? FULL : 0;
        session.apply(drive, appliedStrength, brake, steer, rpm);
    }

    private static double manualSpeedLimit(List<PhysicsBogeyBlockEntity> bogeys, double maximum) {
        boolean curve = bogeys.stream().anyMatch(bogey -> isOnCurve(bogey, true) || isOnCurve(bogey, false));
        return curve ? Math.min(maximum, AllConfigs.server().trains.trainTurningTopSpeed.get()) : maximum;
    }

    private static boolean isOnCurve(PhysicsBogeyBlockEntity bogey, boolean front) {
        var point = bogey.getAxle(front).getTrackPoint();
        return point != null && point.edge != null && point.edge.isTurn();
    }

    private static int driveProjection(PhysicsSession session, BlockPos pos) {
        int projection = pos.getX() * session.forward.getStepX() + pos.getZ() * session.forward.getStepZ();
        return session.stations.reverse ? -projection : projection;
    }

    private static int axis(int keys, int positive, int negative) {
        return ((keys & positive) == 0 ? 0 : 1) - ((keys & negative) == 0 ? 0 : 1);
    }

    private static void release(UUID driver, ServerPlayer player) {
        var state = physics();
        stop(state, state.drivers.remove(driver), player);
    }

    private static void stop(PhysicsDrivingComponents state, PhysicsSession session, ServerPlayer player) {
        session.stations.end();
        session.apply(0, 0, FULL, 0, 0);
        session.stopUntil = session.vehicle.getLevel().getGameTime() + 100;
        state.stopping.put(session.vehicle, session);
        if (player != null) PacketDistributor.sendToPlayer(player, new State(0, 0));
    }

    public static float axleDriveSpeed(PhysicsBogeyBlockEntity bogey) {
        Float rpm = physics().virtualRpm.get(bogey);
        return rpm == null ? bogey.getSpeed() : rpm;
    }

    private PhysicsDriving() {}
}
