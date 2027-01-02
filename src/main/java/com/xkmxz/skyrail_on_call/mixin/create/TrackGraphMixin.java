package com.xkmxz.skyrail_on_call.mixin.create;

import com.simibubi.create.content.trains.graph.TrackGraph;
import com.simibubi.create.content.trains.graph.TrackEdge;
import com.simibubi.create.content.trains.graph.TrackNode;
import com.simibubi.create.content.trains.graph.TrackNodeLocation;
import com.xkmxz.skyrail_on_call.server.train.cache.TrackChanges;
import net.minecraft.world.level.LevelAccessor;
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
abstract class TrackGraphMixin implements SignalControl.TrackRevision, TrackSpatialIndex.Owner, TrackChanges.Owner {
    @Unique private TrackChanges skyrail$changes;

    @Override
    public TrackChanges skyrail$changes() {
        if (skyrail$changes == null) skyrail$changes = new TrackChanges();
        return skyrail$changes;
    }

    @Unique
    private void skyrail$changeEndpoints(TrackNode a, TrackNode b) {
        if (skyrail$changes == null) return;
        skyrail$changes.changed(a.getLocation());
        skyrail$changes.changed(b.getLocation());
    }

    @Inject(method = "putConnection", at = @At("HEAD"))
    private void skyrail$connect(TrackNode a, TrackNode b, TrackEdge edge, CallbackInfoReturnable<Boolean> callback) {
        skyrail$changeEndpoints(a, b);
    }

    @Inject(method = "disconnectNodes", at = @At("HEAD"))
    private void skyrail$disconnect(TrackNode a, TrackNode b, CallbackInfo callback) {
        skyrail$changeEndpoints(a, b);
    }

    @Inject(method = "removeNode", at = @At("HEAD"))
    private void skyrail$remove(LevelAccessor level, TrackNodeLocation node, CallbackInfoReturnable<Boolean> callback) {
        if (skyrail$changes == null) return;
        skyrail$changes.changed(node);
        var graph = (TrackGraph) (Object) this;
        var removed = graph.locateNode(node);
        if (removed != null) {
            for (var neighbor : graph.getConnectionsFrom(removed).keySet()) skyrail$changes.changed(neighbor.getLocation());
        }
    }

    @Unique
    private void skyrail$transferGraph(TrackGraph target) {
        if (skyrail$changes != null) skyrail$changes.reset();
        ((TrackChanges.Owner) target).skyrail$changes().reset();
    }

    @Inject(method = "transferAll", at = @At("HEAD"))
    private void skyrail$merge(TrackGraph target, CallbackInfo callback) {
        skyrail$transferGraph(target);
    }

    @Inject(method = "transfer", at = @At("HEAD"))
    private void skyrail$split(LevelAccessor level, TrackNode node, TrackGraph target, CallbackInfo callback) {
        skyrail$transferGraph(target);
    }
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
