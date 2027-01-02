package com.xkmxz.skyrail_on_call.mixin.create;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.simibubi.create.content.trains.entity.Carriage;
import com.simibubi.create.content.trains.entity.CarriageContraptionEntity;
import com.simibubi.create.content.trains.entity.Navigation;
import com.simibubi.create.content.trains.graph.DiscoveredPath;
import com.simibubi.create.content.trains.station.GlobalStation;
import com.xkmxz.skyrail_on_call.server.train.driving.DriverCruise;
import com.xkmxz.skyrail_on_call.server.train.lifecycle.TemporaryTrains;
import com.xkmxz.skyrail_on_call.server.train.motion.MotionResolver;
import com.xkmxz.skyrail_on_call.server.train.navigation.RemoteTrackDestination;
import com.xkmxz.skyrail_on_call.train.state.CarriageClaimAccess;
import com.xkmxz.skyrail_on_call.train.state.CarriageDrivingAccess;
import java.util.Collection;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Slice;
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

    @WrapOperation(method = "control", at = @At(value = "INVOKE",
        target = "Lcom/simibubi/create/content/trains/entity/Navigation;findNearestApproachable(Z)"
            + "Lcom/simibubi/create/content/trains/station/GlobalStation;"))
    private GlobalStation skyrail$nearbyStation(Navigation navigation, boolean forward,
            Operation<GlobalStation> original, @Local(argsOnly = true) Player player) {
        if (player instanceof ServerPlayer driver && DriverCruise.isDriving(driver, navigation.train)) {
            return RemoteTrackDestination.findCabStation(driver.server, navigation.train, forward,
                () -> original.call(navigation, forward));
        }
        return original.call(navigation, forward);
    }

    @WrapOperation(method = "displayApproachStationMessage", at = @At(value = "INVOKE",
        target = "Lcom/simibubi/create/foundation/utility/CreateLang;translateDirect("
            + "Ljava/lang/String;[Ljava/lang/Object;)Lnet/minecraft/network/chat/MutableComponent;"))
    private MutableComponent skyrail$approachName(String key, Object[] args, Operation<MutableComponent> original,
            @Local(argsOnly = true) Player player, @Local(argsOnly = true) GlobalStation station) {
        if (player instanceof ServerPlayer driver) {
            var name = RemoteTrackDestination.cabName(driver.serverLevel(), station);
            if (name != null) args[1] = name;
        }
        return original.call(key, args);
    }

    // 只处理到站和发车提示，排除后面的制动进度条。
    @ModifyExpressionValue(method = "control", slice = @Slice(
        from = @At(value = "CONSTANT", args = "stringValue=train.arrived_at"),
        to = @At(value = "INVOKE", ordinal = 0,
            target = "Lcom/google/common/base/Strings;repeat(Ljava/lang/String;I)Ljava/lang/String;")),
        at = @At(value = "INVOKE", target = "Lnet/minecraft/network/chat/Component;literal("
            + "Ljava/lang/String;)Lnet/minecraft/network/chat/MutableComponent;"))
    private MutableComponent skyrail$platformName(MutableComponent original, @Local(argsOnly = true) Player player,
            @Local(name = "currentStation") GlobalStation station) {
        if (!(player instanceof ServerPlayer driver)) return original;
        var name = RemoteTrackDestination.cabName(driver.serverLevel(), station);
        return name == null ? original : name.copy();
    }

    @WrapOperation(method = "control", at = @At(value = "INVOKE",
        target = "Lcom/simibubi/create/content/trains/entity/Navigation;findPathTo("
            + "Lcom/simibubi/create/content/trains/station/GlobalStation;D)"
            + "Lcom/simibubi/create/content/trains/graph/DiscoveredPath;"))
    private DiscoveredPath skyrail$pathToStation(Navigation navigation, GlobalStation destination, double maxCost,
            Operation<DiscoveredPath> original) {
        if (destination instanceof RemoteTrackDestination stop) {
            return stop.withEdgePoint(() -> original.call(navigation, destination, maxCost));
        }
        return original.call(navigation, destination, maxCost);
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
