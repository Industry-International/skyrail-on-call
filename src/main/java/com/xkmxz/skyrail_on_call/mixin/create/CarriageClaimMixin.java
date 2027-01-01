package com.xkmxz.skyrail_on_call.mixin.create;

import com.simibubi.create.content.trains.entity.CarriageContraptionEntity;
import com.xkmxz.skyrail_on_call.train.state.CarriageClaimAccess;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@SuppressWarnings("unused")
@Mixin(value = CarriageContraptionEntity.class, remap = false)
abstract class CarriageClaimMixin implements CarriageClaimAccess {
    @Unique
    private static final EntityDataAccessor<Boolean> SKYRAIL_CLAIMABLE =
        SynchedEntityData.defineId(CarriageContraptionEntity.class, EntityDataSerializers.BOOLEAN);

    @Inject(method = "defineSynchedData", at = @At("TAIL"), remap = true)
    private void skyrail$defineClaimable(SynchedEntityData.Builder builder, CallbackInfo callback) {
        builder.define(SKYRAIL_CLAIMABLE, false);
    }

    @Override
    public void skyrail$claimable(boolean claimable) {
        ((CarriageContraptionEntity) (Object) this).getEntityData().set(SKYRAIL_CLAIMABLE, claimable);
    }

    @Override
    public boolean skyrail$isClaimable() {
        return ((CarriageContraptionEntity) (Object) this).getEntityData().get(SKYRAIL_CLAIMABLE);
    }
}
