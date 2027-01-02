package com.xkmxz.skyrail_on_call.mixin.create;

import com.simibubi.create.content.trains.entity.TravellingPoint;
import com.xkmxz.skyrail_on_call.server.train.journey.ProbeTravel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@SuppressWarnings("unused")
@Mixin(value = TravellingPoint.class, remap = false)
abstract class ProbeTravelMixin implements ProbeTravel.Guard {
    @Unique private int skyrail$remaining;

    @Override
    public void skyrail$probeBudget(int remaining) {
        skyrail$remaining = remaining;
    }

    // Create 的正反向跨边循环都经过此处。无效环线可能在一次 travel 内反复查找邻边。
    @Inject(method = "travel(Lcom/simibubi/create/content/trains/graph/TrackGraph;D"
        + "Lcom/simibubi/create/content/trains/entity/TravellingPoint$ITrackSelector;"
        + "Lcom/simibubi/create/content/trains/entity/TravellingPoint$IEdgePointListener;"
        + "Lcom/simibubi/create/content/trains/entity/TravellingPoint$ITurnListener;"
        + "Lcom/simibubi/create/content/trains/entity/TravellingPoint$IPortalListener;)D",
        at = @At(value = "INVOKE", target = "Lcom/simibubi/create/content/trains/graph/TrackGraph;"
            + "getConnectionsFrom(Lcom/simibubi/create/content/trains/graph/TrackNode;)Ljava/util/Map;"),
        cancellable = true)
    private void skyrail$guardProbe(CallbackInfoReturnable<Double> callback) {
        if (skyrail$remaining == 0) return;
        var point = (TravellingPoint) (Object) this;
        if (--skyrail$remaining <= 0 || !Double.isFinite(point.position)
            || point.edge == null || !Double.isFinite(point.edge.getLength())
            || point.edge.getLength() <= 0 && !point.edge.isInterDimensional()) {
            point.blocked = true;
            callback.setReturnValue(Double.NaN);
        }
    }
}
