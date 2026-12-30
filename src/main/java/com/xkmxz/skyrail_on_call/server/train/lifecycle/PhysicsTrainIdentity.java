package com.xkmxz.skyrail_on_call.server.train.lifecycle;

import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;

// Used only when Simurail and Sable are loaded.
public final class PhysicsTrainIdentity {
    private static final String SPAWNED_VEHICLE = "skyrail_on_call:temporary_physics_vehicle";

    private PhysicsTrainIdentity() {}

    static void markSpawned(ServerSubLevel vehicle) {
        var data = vehicle.getUserDataTag();
        if (data == null) data = new CompoundTag();
        data.putUUID(SPAWNED_VEHICLE, vehicle.getUniqueId());
        vehicle.setUserDataTag(data);
    }

    public static boolean contains(ServerLevel level, BlockPos pos) {
        if (!(Sable.HELPER.getContaining(level, pos) instanceof ServerSubLevel vehicle) || vehicle.isRemoved()) {
            return false;
        }
        var data = vehicle.getUserDataTag();
        return data != null && data.hasUUID(SPAWNED_VEHICLE)
            && vehicle.getUniqueId().equals(data.getUUID(SPAWNED_VEHICLE));
    }
}
