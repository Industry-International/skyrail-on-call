package com.xkmxz.skyrail_on_call.server.train.physics;

import com.crystaelix.simurail.content.bogey.PhysicsBogeyBlockEntity;
import com.xkmxz.skyrail_on_call.block.CallSigns;
import com.xkmxz.skyrail_on_call.config.Config;
import com.xkmxz.skyrail_on_call.server.train.lifecycle.PhysicsTrainIdentity;
import com.xkmxz.skyrail_on_call.server.train.network.PhysicsDrivePayload.State;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;

final class PhysicsSession {
    static final int GEARS = 5;
    static final int FULL = 15;
    private static final double INTERACTION_DISTANCE = 8;
    private final PhysicsDrivingComponents state;
    final int id;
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

    PhysicsSession(PhysicsDrivingComponents state, ServerSubLevel vehicle, BlockPos console,
                   Direction forward, List<PhysicsBogeyBlockEntity> bogeys) {
        this.state = state;
        this.id = state.nextSession();
        this.vehicle = vehicle;
        this.console = console.immutable();
        this.forward = forward;
        this.bogeys = bogeys;
        this.stations = state.preferences.computeIfAbsent(vehicle, ignored -> new PhysicsStationCruise());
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
            if (!bogey.isUnpowered()) state.virtualRpm.put(bogey, rpm);
            bogey.setRemoteReverse(console, drive * alignment * Math.signum(bogey.getOptions().getStress()) < 0);
            bogey.setRemoteStrengthOverride(console, strength);
            bogey.setRemoteBrakeOverride(console, brake);
            bogey.setRemoteLeftSteerOverride(console, steer * alignment > 0 ? FULL : 0);
            bogey.setRemoteRightSteerOverride(console, steer * alignment < 0 ? FULL : 0);
        }
    }

    void clearOverrides() {
        for (var bogey : bogeys) {
            state.virtualRpm.remove(bogey);
            if (!bogey.isRemoved()) bogey.removeRemoteController(console);
        }
    }

    double cruiseTarget(double maximum) {
        return maximum * gear / GEARS;
    }

    void sync(ServerPlayer player) {
        PacketDistributor.sendToPlayer(player, new State(id, gear));
        var key = Component.keybind("key.skyrail_on_call.cruise");
        player.displayClientMessage(gear == 0 ? Component.translatable("skyrail_on_call.cruise.manual", key)
            : Component.translatable("skyrail_on_call.cruise.active", gear,
                Math.round(cruiseTarget(Config.maxPhysicsCruiseSpeed()) * 10) / 10.0, key), true);
    }
}
