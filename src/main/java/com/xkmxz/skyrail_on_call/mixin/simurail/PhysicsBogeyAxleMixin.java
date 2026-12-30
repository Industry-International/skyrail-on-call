package com.xkmxz.skyrail_on_call.mixin.simurail;

import com.crystaelix.simurail.content.bogey.PhysicsBogeyAxle;
import com.crystaelix.simurail.content.bogey.PhysicsBogeyBlockEntity;
import com.crystaelix.simurail.api.math.Frame3d;
import com.crystaelix.simurail.api.track.TrackSegment;
import com.crystaelix.simurail.api.track.TrackTypeEntries;
import com.xkmxz.skyrail_on_call.server.train.journey.PhysicsDriving;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import org.joml.Vector3d;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = PhysicsBogeyAxle.class, remap = false)
abstract class PhysicsBogeyAxleMixin {
    @Shadow @Final protected PhysicsBogeyBlockEntity bogey;
    @Shadow @Final protected boolean logicalFront;
    @Shadow protected TrackSegment trackSegment;
    @Shadow protected double targetSpeed;
    @Shadow protected double speed;
    @Shadow protected double slipSpeed;
    @Shadow @Final protected Frame3d bogeyForceFrame;
    @Shadow @Final protected Vector3d queuedTractionForce;

    @Redirect(method = {"updateTrackForces", "updateWorldForces"}, at = @At(value = "INVOKE",
        target = "Lcom/crystaelix/simurail/content/bogey/PhysicsBogeyBlockEntity;getSpeed()F"), require = 2)
    private float skyrail$axleDriveSpeed(PhysicsBogeyBlockEntity bogey) {
        return PhysicsDriving.axleDriveSpeed(bogey);
    }

    @Inject(method = "updateForces", at = @At("RETURN"))
    private void skyrail$recordAxlePhysics(ServerSubLevel subLevel, double delta, CallbackInfo ci) {
        boolean onTrack = trackSegment != null;
        double tractionForce = 0;
        double adhesionLimit = 0;
        double effectiveNormalMass = 0;
        if (onTrack && delta > 0) {
            tractionForce = queuedTractionForce.dot(bogeyForceFrame.direction) / delta;
            double inverseNormalMass = subLevel.getMassTracker().getInverseNormalMass(
                bogeyForceFrame.position, bogeyForceFrame.vertical);
            if (inverseNormalMass > 0 && Double.isFinite(inverseNormalMass)) {
                effectiveNormalMass = 1 / inverseNormalMass;
                double friction = getTrackFriction(trackSegment);
                double adhesionFactor = TrackTypeEntries.getEntry(trackSegment.material())
                    .adhesionFactor().getAsDouble();
                adhesionLimit = adhesionFactor * effectiveNormalMass * Math.clamp(friction, 0.05, 1.0);
            }
        }
        PhysicsDriving.recordAxlePhysics((PhysicsBogeyAxle) (Object) this, logicalFront, targetSpeed, speed,
            slipSpeed, tractionForce, adhesionLimit, effectiveNormalMass, onTrack);
    }

    @Shadow protected abstract double getTrackFriction(TrackSegment trackSegment);
}
