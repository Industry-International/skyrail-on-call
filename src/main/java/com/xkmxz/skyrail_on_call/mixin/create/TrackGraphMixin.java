package com.xkmxz.skyrail_on_call.mixin.create;

import com.simibubi.create.content.trains.graph.TrackGraph;
import com.xkmxz.skyrail_on_call.server.train.navigation.TrackSpatialIndex;
import com.xkmxz.skyrail_on_call.server.train.signal.SignalControl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@SuppressWarnings("unused")
@Mixin(value = TrackGraph.class, remap = false)
abstract class TrackGraphMixin implements SignalControl.TrackRevision, TrackSpatialIndex.Owner {
    @Unique private long skyrail$trackRevision;
    @Unique private TrackSpatialIndex skyrail$index;

    @Override
    public TrackSpatialIndex skyrail$trackIndex() {
        var graph = (TrackGraph) (Object) this;
        if (skyrail$index == null || skyrail$index.outdated(graph)) skyrail$index = new TrackSpatialIndex(graph);
        return skyrail$index;
    }

    @Override
    public long skyrail$revision() {
        return skyrail$trackRevision;
    }

    // Create 的节点校验和无法识别只修改边或轨道点的操作。
    @Inject(method = {"invalidateBounds", "disconnectNodes", "transfer", "transferAll", "addPoint"}, at = @At("HEAD"))
    private void skyrail$invalidateRoute(CallbackInfo callback) {
        skyrail$index = null;
        skyrail$trackRevision++;
    }

    @Inject(method = {"putConnection", "removePoint", "removeNode"}, at = @At("HEAD"))
    private void skyrail$invalidateConnection(CallbackInfoReturnable<?> callback) {
        skyrail$index = null;
        skyrail$trackRevision++;
    }
}
