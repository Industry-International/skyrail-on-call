package com.xkmxz.skyrail_on_call.mixin.simurail;

import com.crystaelix.simurail.content.bogey.PhysicsBogeyAxle;
import com.crystaelix.simurail.content.bogey.PhysicsBogeyBlockEntity;
import com.xkmxz.skyrail_on_call.server.train.physics.PhysicsDriving;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@SuppressWarnings("unused")
@Mixin(value = PhysicsBogeyAxle.class, remap = false)
abstract class PhysicsBogeyAxleMixin {
    @Redirect(method = {"updateTrackForces", "updateWorldForces"}, at = @At(value = "INVOKE",
        target = "Lcom/crystaelix/simurail/content/bogey/PhysicsBogeyBlockEntity;getSpeed()F"), require = 2)
    private float skyrail$axleDriveSpeed(PhysicsBogeyBlockEntity bogey) {
        return PhysicsDriving.axleDriveSpeed(bogey);
    }
}
