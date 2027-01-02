package com.xkmxz.skyrail_on_call.mixin.create;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import com.simibubi.create.content.trains.entity.Navigation;
import com.simibubi.create.content.trains.entity.Train;
import com.simibubi.create.content.trains.graph.TrackEdge;
import com.simibubi.create.content.trains.graph.TrackNode;
import com.xkmxz.skyrail_on_call.server.train.navigation.RemoteTrackDestination;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainChange;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainRuntime;
import java.util.Map;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@SuppressWarnings("unused")
@Mixin(value = Navigation.class, remap = false)
abstract class NavigationMixin {
    @Shadow public Train train;

    @Inject(method = "startNavigation", at = @At("RETURN"))
    private void skyrail$navigationStarted(CallbackInfoReturnable<Double> callback) {
        TrainRuntime.changed(train, TrainChange.NAVIGATION);
    }

    @Inject(method = "cancelNavigation", at = @At("RETURN"))
    private void skyrail$navigationCancelled(CallbackInfo callback) {
        TrainRuntime.changed(train, TrainChange.NAVIGATION);
    }

    // Filter after Create counts branches, so the path still records the selected switch.
    @SuppressWarnings("LocalMayUseName")
    @ModifyExpressionValue(method = "search(DDZLjava/util/ArrayList;Lcom/simibubi/create/content/trains/entity/Navigation$StationTest;)V",
        at = @At(value = "INVOKE", target = "Ljava/util/Set;contains(Ljava/lang/Object;)Z"))
    private boolean skyrail$detour(boolean compatible, @Local Map.Entry<TrackNode, TrackEdge> target) {
        return compatible && RemoteTrackDestination.permits(target.getValue());
    }
}
