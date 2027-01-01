package com.xkmxz.skyrail_on_call.mixin.create;

import com.simibubi.create.content.trains.station.StationBlockEntity;
import com.xkmxz.skyrail_on_call.config.Config;
import com.xkmxz.skyrail_on_call.server.train.lifecycle.TemporaryTrains;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@SuppressWarnings("unused")
@Mixin(value = StationBlockEntity.class, remap = false)
abstract class StationDisassemblyMixin {
    @Inject(method = "tryDisassembleTrain", at = @At("HEAD"), cancellable = true)
    private void skyrail$checkDisassembly(ServerPlayer sender, CallbackInfoReturnable<Boolean> callback) {
        if (Config.allowStandardStationDisassembly()) return;
        var station = ((StationBlockEntity) (Object) this).getStation();
        var train = station == null ? null : station.getPresentTrain();
        if (train != null && TemporaryTrains.isSummoned(train)) {
            if (sender != null) sender.sendSystemMessage(Component.translatable("skyrail_on_call.train_editor.use_editor"));
            callback.setReturnValue(false);
        }
    }
}
