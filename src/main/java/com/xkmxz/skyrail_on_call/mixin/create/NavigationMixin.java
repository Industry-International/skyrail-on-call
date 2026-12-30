package com.xkmxz.skyrail_on_call.mixin.create;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import com.simibubi.create.content.trains.entity.Navigation;
import com.simibubi.create.content.trains.graph.TrackEdge;
import com.simibubi.create.content.trains.graph.TrackNode;
import com.xkmxz.skyrail_on_call.server.train.journey.RemoteTrackDestination;
import java.util.Map;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(value = Navigation.class, remap = false)
abstract class NavigationMixin {
    // Filter after Create counts branches, so the path still records the selected switch.
    @ModifyExpressionValue(method = "search(DDZLjava/util/ArrayList;Lcom/simibubi/create/content/trains/entity/Navigation$StationTest;)V",
        at = @At(value = "INVOKE", target = "Ljava/util/Set;contains(Ljava/lang/Object;)Z"))
    private boolean skyrail$detour(boolean compatible, @Local Map.Entry<TrackNode, TrackEdge> target) {
        return compatible && RemoteTrackDestination.permits(target.getValue());
    }
}
