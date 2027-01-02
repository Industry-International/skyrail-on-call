package com.xkmxz.skyrail_on_call.mixin.create;

import com.simibubi.create.content.trains.station.StationBlockEntity;
import com.xkmxz.skyrail_on_call.server.callsign.StationBindings;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;

@SuppressWarnings("unused")
@Mixin(value = StationBlockEntity.class, remap = false)
abstract class StationNameMixin {
    @Inject(method = "updateName", at = @At("HEAD"))
    private void skyrail$capturePreviousName(String name, CallbackInfoReturnable<Boolean> callback,
                                             @Share("previousName") LocalRef<String> previous) {
        var block = (StationBlockEntity) (Object) this;
        if (!(block.getLevel() instanceof ServerLevel)) return;
        var station = block.getStation();
        if (station != null) previous.set(station.name);
    }

    @Inject(method = "updateName", at = @At("RETURN"))
    private void skyrail$stationRenamed(String name, CallbackInfoReturnable<Boolean> callback,
                                       @Share("previousName") LocalRef<String> previous) {
        var station = (StationBlockEntity) (Object) this;
        if (callback.getReturnValueZ() && !name.equals(previous.get()) && station.getLevel() instanceof ServerLevel level) {
            StationBindings.get(level).stationRenamed(level, station);
        }
    }

    @Inject(method = "lazyTick", at = @At("TAIL"))
    private void skyrail$syncStationName(CallbackInfo callback) {
        var station = (StationBlockEntity) (Object) this;
        if (station.getLevel() instanceof ServerLevel level) {
            StationBindings.get(level).syncName(level, station);
        }
    }
}
