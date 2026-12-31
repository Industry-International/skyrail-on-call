package com.xkmxz.skyrail_on_call.server.train.journey;

import static com.xkmxz.skyrail_on_call.server.train.journey.PhysicsDrivePayload.*;

import com.crystaelix.simurail.config.SimurailConfig;
import com.crystaelix.simurail.content.bogey.PhysicsBogeyBlockEntity;
import com.simibubi.create.infrastructure.config.AllConfigs;
import com.xkmxz.skyrail_on_call.block.CallSigns;
import com.xkmxz.skyrail_on_call.config.Config;
import com.xkmxz.skyrail_on_call.server.menu.TrainSettingsMenu;
import com.xkmxz.skyrail_on_call.server.train.lifecycle.PhysicsTrainIdentity;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.joml.Vector3d;

// Loaded only when Simurail and Sable are installed.
public final class PhysicsDriving {
    private static final int GEARS = 5;
    private static final int FULL = 15;
    private static final int COAST_BRAKE = 3;
    private static final double INTERACTION_DISTANCE = 8;
    private static final Map<UUID, Session> DRIVERS = new HashMap<>();
    private static final Map<ServerSubLevel, PhysicsStationCruise> PREFERENCES = new WeakHashMap<>();
    private static final Map<PhysicsBogeyBlockEntity, Float> VIRTUAL_RPM = new ConcurrentHashMap<>();
    private static final Map<ServerSubLevel, Session> STOPPING = new HashMap<>();
    private static int nextSession;

    private static final class Session {
        final int id = ++nextSession;
        final ServerSubLevel vehicle;
        final BlockPos console;
        final Direction forward;
        final List<PhysicsBogeyBlockEntity> bogeys;
        final PhysicsStationCruise stations;
        final PhysicsCruiseController cruise = new PhysicsCruiseController();
        long lastInput;
        int keys;
        int gear;
        long stopUntil;

        Session(ServerSubLevel vehicle, BlockPos console, Direction forward, List<PhysicsBogeyBlockEntity> bogeys) {
            this.vehicle = vehicle;
            this.console = console.immutable();
            this.forward = forward;
            this.bogeys = bogeys;
            this.stations = PREFERENCES.computeIfAbsent(vehicle, ignored -> new PhysicsStationCruise());
            lastInput = vehicle.getLevel().getGameTime();
        }

        boolean valid(ServerPlayer player) {
            var level = vehicle.getLevel();
            //noinspection resource
            return player != null && player.isAlive() && !player.isSpectator() && player.serverLevel() == level
                && !vehicle.isRemoved() && PhysicsTrainIdentity.find(level, console) == vehicle
                && level.getBlockState(console).is(CallSigns.SIMURAIL_DRIVER_CONSOLE.get())
                && Sable.HELPER.distanceSquaredWithSubLevels(level, player.position(), Vec3.atCenterOf(console))
                    <= INTERACTION_DISTANCE * INTERACTION_DISTANCE
                && bogeys.stream().noneMatch(PhysicsBogeyBlockEntity::isRemoved);
        }

        void apply(int drive, int strength, int brake, int steer, float rpm) {
            for (var bogey : bogeys) {
                if (bogey.isRemoved()) continue;
                int alignment = bogey.getFacing() == forward ? 1 : -1;
                if (!bogey.isUnpowered()) VIRTUAL_RPM.put(bogey, rpm);
                bogey.setRemoteReverse(console, drive * alignment * Math.signum(bogey.getOptions().getStress()) < 0);
                bogey.setRemoteStrengthOverride(console, strength);
                bogey.setRemoteBrakeOverride(console, brake);
                bogey.setRemoteLeftSteerOverride(console, steer * alignment > 0 ? FULL : 0);
                bogey.setRemoteRightSteerOverride(console, steer * alignment < 0 ? FULL : 0);
            }
        }

        void clearOverrides() {
            for (var bogey : bogeys) {
                VIRTUAL_RPM.remove(bogey);
                if (!bogey.isRemoved()) bogey.removeRemoteController(console);
            }
        }

        void sync(ServerPlayer player) {
            PacketDistributor.sendToPlayer(player, new State(id, gear));
            var key = Component.keybind("key.skyrail_on_call.cruise");
            player.displayClientMessage(gear == 0 ? Component.translatable("skyrail_on_call.cruise.manual", key)
                : Component.translatable("skyrail_on_call.cruise.active", gear,
                    Math.round(cruiseTarget(Config.maxPhysicsCruiseSpeed(), gear) * 10) / 10.0, key), true);
        }
    }

    public static String use(ServerPlayer player, BlockPos console, Direction forward) {
        var level = player.serverLevel();
        var vehicle = PhysicsTrainIdentity.find(level, console);
        if (vehicle == null) return "skyrail_on_call.physics_console.unrecognized";
        var current = DRIVERS.get(player.getUUID());
        if (current != null && current.vehicle == vehicle && current.console.equals(console)) {
            release(player.getUUID(), player);
            return "skyrail_on_call.physics_console.released";
        }
        if (DRIVERS.values().stream().anyMatch(session -> session.vehicle == vehicle)) {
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
        var session = new Session(vehicle, console, forward, bogeys);
        if (!session.valid(player)) return "skyrail_on_call.physics_console.unrecognized";
        if (current != null) release(player.getUUID(), player);
        var stopping = STOPPING.remove(vehicle);
        if (stopping != null) stopping.clearOverrides();
        DRIVERS.put(player.getUUID(), session);
        session.sync(player);
        return null;
    }

    static void input(ServerPlayer player, PhysicsDrivePayload payload) {
        var session = DRIVERS.get(player.getUUID());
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
        var session = DRIVERS.get(player.getUUID());
        return session != null && session.id == sessionId && session.valid(player);
    }

    public static boolean configure(ServerPlayer player, int sessionId, int seconds, boolean skip, boolean reverse) {
        if (!canConfigure(player, sessionId) || seconds < 1 || seconds > Config.MAX_STATION_STOP_SECONDS) return false;
        var session = DRIVERS.get(player.getUUID());
        if (session.stations.reverse != reverse) session.cruise.reset();
        session.stations.configure(seconds, skip, reverse);
        player.displayClientMessage(Component.translatable("skyrail_on_call.station.saved"), true);
        return true;
    }

    private static void setGear(ServerPlayer player, Session session, int gear) {
        if (session.gear == gear) return;
        session.cruise.reset();
        if (gear == 0) session.stations.end();
        session.gear = gear;
        session.sync(player);
    }

    public static void tick(ServerTickEvent.Post event) {
        var iterator = DRIVERS.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            var session = entry.getValue();
            var player = event.getServer().getPlayerList().getPlayer(entry.getKey());
            if (!session.valid(player) || session.vehicle.getLevel().getGameTime() - session.lastInput > 20) {
                stop(session, player);
                iterator.remove();
            } else {
                drive(session, player);
            }
        }
        STOPPING.values().removeIf(session -> {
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

    private static void drive(Session session, ServerPlayer player) {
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
            double requested = cruiseTarget(configuredMaximum, session.gear);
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

    private static double cruiseTarget(double maximum, int gear) {
        return maximum * gear / GEARS;
    }

    private static double manualSpeedLimit(List<PhysicsBogeyBlockEntity> bogeys, double maximum) {
        boolean curve = bogeys.stream().anyMatch(bogey -> isOnCurve(bogey, true) || isOnCurve(bogey, false));
        return curve ? Math.min(maximum, AllConfigs.server().trains.trainTurningTopSpeed.get()) : maximum;
    }

    private static boolean isOnCurve(PhysicsBogeyBlockEntity bogey, boolean front) {
        var point = bogey.getAxle(front).getTrackPoint();
        return point != null && point.edge != null && point.edge.isTurn();
    }

    private static int driveProjection(Session session, BlockPos pos) {
        int projection = pos.getX() * session.forward.getStepX() + pos.getZ() * session.forward.getStepZ();
        return session.stations.reverse ? -projection : projection;
    }

    private static int axis(int keys, int positive, int negative) {
        return ((keys & positive) == 0 ? 0 : 1) - ((keys & negative) == 0 ? 0 : 1);
    }

    private static void release(UUID driver, ServerPlayer player) {
        stop(DRIVERS.remove(driver), player);
    }

    private static void stop(Session session, ServerPlayer player) {
        session.stations.end();
        session.apply(0, 0, FULL, 0, 0);
        session.stopUntil = session.vehicle.getLevel().getGameTime() + 100;
        STOPPING.put(session.vehicle, session);
        if (player != null) PacketDistributor.sendToPlayer(player, new State(0, 0));
    }

    public static void reset(@SuppressWarnings("unused") ServerStoppedEvent event) {
        DRIVERS.clear();
        PREFERENCES.clear();
        STOPPING.clear();
        VIRTUAL_RPM.clear();
    }

    public static float axleDriveSpeed(PhysicsBogeyBlockEntity bogey) {
        Float rpm = VIRTUAL_RPM.get(bogey);
        return rpm == null ? bogey.getSpeed() : rpm;
    }

    private PhysicsDriving() {}
}
