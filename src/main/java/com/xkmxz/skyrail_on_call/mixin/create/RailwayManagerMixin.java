package com.xkmxz.skyrail_on_call.mixin.create;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.simibubi.create.Create;
import com.simibubi.create.content.trains.GlobalRailwayManager;
import com.simibubi.create.content.trains.entity.Train;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainRuntime;
import java.util.Map;
import java.util.UUID;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@SuppressWarnings("unused")
@Mixin(value = GlobalRailwayManager.class, remap = false)
abstract class RailwayManagerMixin {
    // Create 在等待队列和行驶队列末尾直接移除失效列车。
    @WrapOperation(method = "tickTrains", at = @At(value = "INVOKE",
        target = "Ljava/util/Map;remove(Ljava/lang/Object;)Ljava/lang/Object;"))
    private Object skyrail$expired(Map<?, ?> map, Object key, Operation<Object> original) {
        var removed = original.call(map, key);
        if (map == Create.RAILWAYS.trains && removed instanceof Train train) TrainRuntime.registryChanged(train.id);
        return removed;
    }

    @Inject(method = "addTrain", at = @At("RETURN"))
    private void skyrail$adding(Train train, CallbackInfo ci) {
        if ((Object) this == Create.RAILWAYS) TrainRuntime.registryChanged(train.id);
    }

    @Inject(method = "removeTrain", at = @At("RETURN"))
    private void skyrail$removing(UUID id, CallbackInfo ci) {
        if ((Object) this == Create.RAILWAYS) TrainRuntime.registryChanged(id);
    }
}
