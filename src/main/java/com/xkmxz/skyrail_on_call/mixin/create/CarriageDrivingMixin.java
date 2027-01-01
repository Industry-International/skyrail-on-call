package com.xkmxz.skyrail_on_call.mixin.create;

import com.simibubi.create.content.trains.entity.Carriage;
import com.simibubi.create.content.trains.entity.CarriageContraptionEntity;
import com.xkmxz.skyrail_on_call.server.train.driving.DriverCruise;
import com.xkmxz.skyrail_on_call.server.train.lifecycle.TemporaryTrains;
import com.xkmxz.skyrail_on_call.server.train.motion.MotionResolver;
import com.xkmxz.skyrail_on_call.train.state.CarriageClaimAccess;
import com.xkmxz.skyrail_on_call.train.state.CarriageDrivingAccess;
import java.util.Collection;
import net.minecraft.core.BlockPos;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@SuppressWarnings("unused")
@Mixin(value = CarriageContraptionEntity.class, remap = false)
abstract class CarriageDrivingMixin implements CarriageDrivingAccess {
    @Unique
    private static final EntityDataAccessor<Integer> SKYRAIL_CRUISE_GEAR =
        SynchedEntityData.defineId(CarriageContraptionEntity.class, EntityDataSerializers.INT);

    @Inject(method = "defineSynchedData", at = @At("TAIL"), remap = true)
    private void skyrail$defineGear(SynchedEntityData.Builder builder, CallbackInfo callback) {
        builder.define(SKYRAIL_CRUISE_GEAR, -1);
    }

    @Inject(method = "setCarriage", at = @At("RETURN"))
    private void skyrail$syncDriving(Carriage carriage, CallbackInfo callback) {
        var entity = (CarriageContraptionEntity) (Object) this;
        //noinspection resource
        if (!entity.level().isClientSide()) {
            var train = carriage.train;
            skyrail$cruiseGear(DriverCruise.gear(train));
            ((CarriageClaimAccess) entity).skyrail$claimable(train != null && !train.invalid
                && TemporaryTrains.isTemporary(TemporaryTrains.data(train)));
        }
    }

    @Inject(method = "startControlling", at = @At("RETURN"))
    private void skyrail$startDriving(BlockPos controlsLocalPos, Player player, CallbackInfoReturnable<Boolean> result) {
        if (player instanceof ServerPlayer driver && result.getReturnValueZ()) {
            DriverCruise.start((CarriageContraptionEntity) (Object) this, controlsLocalPos, driver);
        }
    }

    @Inject(method = "control", at = @At("HEAD"), cancellable = true)
    private void skyrail$manualInput(BlockPos controlsLocalPos, Collection<Integer> heldControls, Player player,
                                    CallbackInfoReturnable<Boolean> result) {
        // Mixin 在运行时织入目标类，this 的实际类型由目标类决定。
        //noinspection ConstantValue
        if (player instanceof ServerPlayer driver
            && DriverCruise.handleControls((CarriageContraptionEntity) (Object) this, controlsLocalPos, heldControls, driver)) {
            result.setReturnValue(true);
        }
    }

    // Create 接受玩家输入并计算完速度后立即套用本刻约束，普通列车也走这里。
    @Inject(method = "control", at = @At(value = "INVOKE",
        target = "Lcom/simibubi/create/content/trains/entity/Train;approachTargetSpeed(F)V", shift = At.Shift.AFTER))
    private void skyrail$playerSpeed(BlockPos controlsLocalPos, Collection<Integer> heldControls, Player player,
                                    CallbackInfoReturnable<Boolean> result) {
        if (player instanceof ServerPlayer) {
            MotionResolver.playerInput(((CarriageContraptionEntity) (Object) this).getCarriage().train);
        }
    }

    @Override
    public int skyrail$cruiseGear() {
        return ((CarriageContraptionEntity) (Object) this).getEntityData().get(SKYRAIL_CRUISE_GEAR);
    }

    @Override
    public void skyrail$cruiseGear(int gear) {
        ((CarriageContraptionEntity) (Object) this).getEntityData().set(SKYRAIL_CRUISE_GEAR, gear);
    }
}
