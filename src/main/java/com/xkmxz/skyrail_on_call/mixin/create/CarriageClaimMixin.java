package com.xkmxz.skyrail_on_call.mixin.create;

import com.simibubi.create.content.trains.entity.CarriageContraptionEntity;
import com.xkmxz.skyrail_on_call.server.train.lifecycle.TemporaryTrains;
import com.xkmxz.skyrail_on_call.train.state.CarriageClaimAccess;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = CarriageContraptionEntity.class, remap = false)
abstract class CarriageClaimMixin implements CarriageClaimAccess {
    @Unique
    private static final EntityDataAccessor<Boolean> SKYRAIL_CLAIMABLE =
        SynchedEntityData.defineId(CarriageContraptionEntity.class, EntityDataSerializers.BOOLEAN);

    @Inject(method = "defineSynchedData", at = @At("TAIL"), remap = true)
    private void skyrail$defineClaimable(SynchedEntityData.Builder builder, CallbackInfo callback) {
        builder.define(SKYRAIL_CLAIMABLE, false);
    }

    @Inject(method = "tick", at = @At("TAIL"), remap = true)
    private void skyrail$syncClaimable(CallbackInfo callback) {
        var entity = (CarriageContraptionEntity) (Object) this;
        if (!entity.level().isClientSide()) {
            var carriage = entity.getCarriage();
            entity.getEntityData().set(SKYRAIL_CLAIMABLE, carriage != null && carriage.train != null
                && !carriage.train.invalid && TemporaryTrains.isTemporary(TemporaryTrains.data(carriage.train)));
        }
    }

    @Override
    public boolean skyrail$isClaimable() {
        return ((CarriageContraptionEntity) (Object) this).getEntityData().get(SKYRAIL_CLAIMABLE);
    }
}
