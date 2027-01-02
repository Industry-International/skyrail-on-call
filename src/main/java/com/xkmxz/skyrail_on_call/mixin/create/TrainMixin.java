package com.xkmxz.skyrail_on_call.mixin.create;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.simibubi.create.content.trains.entity.Train;
import com.simibubi.create.content.trains.graph.DimensionPalette;
import com.simibubi.create.content.trains.graph.TrackGraph;
import com.simibubi.create.content.trains.station.GlobalStation;
import com.xkmxz.skyrail_on_call.server.train.driving.DriverCruise;
import com.xkmxz.skyrail_on_call.server.train.lifecycle.TemporaryTrains;
import com.xkmxz.skyrail_on_call.server.train.motion.MotionResolver;
import com.xkmxz.skyrail_on_call.server.train.navigation.RemoteTrackDestination;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainPhase;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainChange;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainRuntime;
import com.xkmxz.skyrail_on_call.server.train.safety.TrainSafety;
import com.xkmxz.skyrail_on_call.server.train.signal.SignalControl;
import com.xkmxz.skyrail_on_call.train.state.CarriageClaimAccess;
import com.xkmxz.skyrail_on_call.train.state.CarriageDrivingAccess;
import com.xkmxz.skyrail_on_call.train.state.JourneyState;
import com.xkmxz.skyrail_on_call.train.state.StationOccupancy;
import com.xkmxz.skyrail_on_call.train.state.TemporaryTrain;
import java.util.Map;
import java.util.UUID;
import net.createmod.catnip.data.Pair;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@SuppressWarnings("unused")
@Mixin(value = Train.class, remap = false)
abstract class TrainMixin implements TemporaryTrain, TrainRuntime.Motion {
    @Unique private boolean skyrail$moved;
    @Unique private ResourceKey<Level> skyrail$movementDimension;
    @Unique private boolean skyrail$commandSpawned;
    @Unique private int skyrail$lastGear = Integer.MIN_VALUE;
    @Unique private boolean skyrail$lastClaimable;
    @Unique private UUID skyrail$claimant;
    @Unique private String skyrail$templateId = "";
    @Unique private JourneyState skyrail$journey;
    @Unique private GlobalPos skyrail$station;
    @Unique private StationOccupancy skyrail$occupancy;

    @Override
    public StationOccupancy skyrail$occupancy() { return skyrail$occupancy; }

    @Override
    public void skyrail$occupancy(StationOccupancy occupancy) { skyrail$occupancy = occupancy; }
    @Unique private long skyrail$emptySince = -1;

    @Unique private int skyrail$stationStopSeconds;
    @Unique private boolean skyrail$skipStations;
    @Unique private boolean skyrail$reverseCruise;

    @Override
    public int skyrail$stationStopSeconds() {
        return skyrail$stationStopSeconds;
    }

    @Override
    public boolean skyrail$skipStations() {
        return skyrail$skipStations;
    }

    @Override
    public boolean skyrail$reverseCruise() {
        return skyrail$reverseCruise;
    }

    @Override
    public void skyrail$cruisePreferences(int seconds, boolean skip, boolean reverse) {
        skyrail$stationStopSeconds = seconds;
        skyrail$skipStations = skip;
        skyrail$reverseCruise = reverse;
    }

    @Override
    public String skyrail$templateId() {
        return skyrail$templateId;
    }

    @Override
    public void skyrail$templateId(String id) {
        skyrail$templateId = id;
    }

    @Override
    public UUID skyrail$claimant() {
        return skyrail$claimant;
    }

    @Override
    public void skyrail$claimant(UUID owner) {
        if (!java.util.Objects.equals(skyrail$claimant, owner)) {
            skyrail$cruisePreferences(0, false, false);
        }
        skyrail$claimant = owner;
        TrainRuntime.changed((Train) (Object) this, TrainChange.IDENTITY);
    }

    @Override
    public JourneyState skyrail$journey() {
        return skyrail$journey;
    }

    @Override
    public void skyrail$journey(JourneyState journey) {
        skyrail$journey = journey;
        TrainRuntime.changed((Train) (Object) this, TrainChange.NAVIGATION);
    }

    @Override
    public boolean skyrail$commandSpawned() {
        return skyrail$commandSpawned;
    }

    @Override
    public void skyrail$markCommandSpawned() {
        skyrail$commandSpawned = true;
        TrainRuntime.changed((Train) (Object) this, TrainChange.IDENTITY);
    }

    @Override
    public GlobalPos skyrail$station() {
        return skyrail$station;
    }

    @Override
    public void skyrail$station(GlobalPos station) {
        skyrail$station = station;
        TrainRuntime.changed((Train) (Object) this, TrainChange.STATION);
        if (station == null) skyrail$occupancy = null;
    }

    @Override
    public long skyrail$emptySince() {
        return skyrail$emptySince;
    }

    @Override
    public void skyrail$emptySince(long gameTime) {
        skyrail$emptySince = gameTime;
    }

    @Inject(method = {"hasForwardConductor", "hasBackwardConductor"}, at = @At("HEAD"), cancellable = true)
    private void skyrail$automaticNavigationConductor(CallbackInfoReturnable<Boolean> callback) {
        if (RemoteTrackDestination.hasAutomaticConductor((Train) (Object) this)) callback.setReturnValue(true);
    }

    @Inject(method = "earlyTick", at = @At("TAIL"))
    private void skyrail$restoreCruiseReservations(Level level, CallbackInfo callback) {
        if (level.isClientSide) return;
        Train train = (Train) (Object) this;
        SignalControl.earlyTick(train);
    }

    @Inject(method = "tick", at = @At(value = "INVOKE",
        target = "Lcom/simibubi/create/content/trains/entity/Train;tickPassiveSlowdown()V", shift = At.Shift.AFTER))
    private void skyrail$beforeMovement(Level level, CallbackInfo callback) {
        if (level.isClientSide) return;
        var previous = TrainRuntime.enterMovement(TrainPhase.MOVEMENT);
        try {
            // 注入方法在目标 Train 实例上执行。
            //noinspection DataFlowIssue
            MotionResolver.beforeMovement((Train) (Object) this, level);
        } finally {
            TrainRuntime.leaveMovement(previous);
        }
    }

    @ModifyExpressionValue(method = "tick", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/util/Mth;clamp(DDD)D"))
    private double skyrail$restoreSpeedAfterStall(double speed, Level level) {
        return level.isClientSide ? speed : MotionResolver.restoredSpeed((Train) (Object) this, speed);
    }

    // 只拦截实际碰撞，保留导航、生成及前方探测对 findCollidingTrain 的调用。
    @ModifyExpressionValue(method = "collideWithOtherTrains", at = @At(value = "INVOKE",
        target = "Lcom/simibubi/create/content/trains/entity/Train;findCollidingTrain("
            + "Lnet/minecraft/world/level/Level;Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/Vec3;"
            + "Lnet/minecraft/resources/ResourceKey;)Lnet/createmod/catnip/data/Pair;"))
    private Pair<Train, Vec3> skyrail$interceptCollision(Pair<Train, Vec3> hit, Level level) {
        // Mixin 在运行时织入目标类，this 的实际类型由目标类决定。
        //noinspection ConstantValue
        if (hit == null || level.isClientSide) return hit;
        var previous = TrainRuntime.enterMovement(TrainPhase.TRAVEL);
        try {
            //noinspection DataFlowIssue
            return TrainSafety.intercept((Train) (Object) this, hit.getFirst()) ? null : hit;
        } finally {
            TrainRuntime.leaveMovement(previous);
        }
    }

    @Inject(method = "updateNavigationTarget", at = @At("HEAD"))
    private void skyrail$trackDeparture(Level level, double distance, CallbackInfo callback) {
        if (!level.isClientSide && skyrail$occupancy != null && skyrail$occupancy.move(distance))
            com.simibubi.create.Create.RAILWAYS.markTracksDirty();
    }

    @Inject(method = {"detachFromTracks", "reattachToTracks"}, at = @At("RETURN"))
    private void skyrail$tracksChanged(CallbackInfo callback) {
        TrainRuntime.changed((Train) (Object) this, TrainChange.POSITION);
    }

    // Create 会在一辆车的 Tick 内同时撞停两辆车，另一辆车的 Tick 无法捕获这次变化。
    @Inject(method = "crash", at = @At("RETURN"))
    private void skyrail$crashed(CallbackInfo callback) {
        TrainRuntime.changed((Train) (Object) this, TrainChange.POSITION);
    }

    @Override
    public void skyrail$wheelMoved(ResourceKey<Level> dimension) {
        // 换边或跨维度时需要同时清理旧网格并更新维度归属。
        if (!skyrail$moved) skyrail$movementDimension = dimension;
        else if (skyrail$movementDimension != dimension) skyrail$movementDimension = null;
        skyrail$moved = true;
    }

    @WrapMethod(method = "tick")
    private void skyrail$tickRemoteDestination(Level level, Operation<Void> original) {
        Train train = (Train) (Object) this;
        var graph = train.graph;
        boolean invalid = train.invalid;
        var stationBeforeTick = train.currentStation;
        boolean waitingBeforeTick = train.navigation.waitingForSignal != null;
        if (train.navigation.destination instanceof RemoteTrackDestination destination) {
            destination.tick(train, level, () -> original.call(level));
        } else {
            original.call(level);
        }
        if (!level.isClientSide) {
            if (graph != train.graph || invalid != train.invalid || skyrail$moved && skyrail$movementDimension == null) {
                TrainRuntime.changed(train, TrainChange.POSITION);
            } else if (skyrail$moved) {
                TrainRuntime.moved(train, skyrail$movementDimension);
            }
            skyrail$moved = false;
            if (!java.util.Objects.equals(stationBeforeTick, train.currentStation))
                TrainRuntime.changed(train, TrainChange.STATION);
            boolean waitingAfterTick = train.navigation.waitingForSignal != null;
            if (waitingBeforeTick != waitingAfterTick) TrainRuntime.changed(train, TrainChange.SIGNAL);
            int gear = DriverCruise.gear(train);
            boolean claimable = !train.invalid && TemporaryTrains.isTemporary(this);
            if (gear == skyrail$lastGear && claimable == skyrail$lastClaimable) return;
            for (var carriage : train.carriages) {
                carriage.forEachPresentEntity(entity -> {
                    if (gear != skyrail$lastGear) ((CarriageDrivingAccess) entity).skyrail$cruiseGear(gear);
                    if (claimable != skyrail$lastClaimable) ((CarriageClaimAccess) entity).skyrail$claimable(claimable);
                });
            }
            skyrail$lastGear = gear;
            skyrail$lastClaimable = claimable;
        }
    }

    @Inject(method = "arriveAt", at = @At("HEAD"), cancellable = true)
    private void skyrail$arriveAtRemoteDestination(GlobalStation station, CallbackInfo callback) {
        if (station instanceof RemoteTrackDestination destination) {
            destination.finishArrival((Train) (Object) this);
            callback.cancel();
        }
    }

    @Inject(method = "write", at = @At("RETURN"))
    private void skyrail$save(DimensionPalette dimensions, HolderLookup.Provider registries,
                             CallbackInfoReturnable<CompoundTag> callback) {
        Train train = (Train) (Object) this;
        if (train.navigation.destination instanceof RemoteTrackDestination) {
            CompoundTag saved = callback.getReturnValue();
            // The temporary destination belongs only to this server session.
            saved.remove("Navigation");
            saved.remove("SpeedBeforeStall");
            saved.putDouble("Speed", 0);
            saved.putDouble("TargetSpeed", 0);
        }
        if (skyrail$station == null && !skyrail$commandSpawned && skyrail$claimant == null) {
            return;
        }
        CompoundTag tag = new CompoundTag();
        if (skyrail$claimant != null) {
            tag.putUUID("Claimant", skyrail$claimant);
            if (skyrail$stationStopSeconds > 0) {
                tag.putInt("StationStopSeconds", skyrail$stationStopSeconds);
            }
            tag.putBoolean("SkipStations", skyrail$skipStations);
            tag.putBoolean("ReverseCruise", skyrail$reverseCruise);
        } else if (skyrail$station != null) {
            tag.putString("Dimension", skyrail$station.dimension().location().toString());
            tag.putLong("Sign", skyrail$station.pos().asLong());
            if (skyrail$occupancy != null) tag.put("Occupancy", skyrail$occupancy.save());
            if (skyrail$journey != null) {
                tag.put("Journey", skyrail$journey.save());
            }
        } else {
            tag.putBoolean("CommandSpawned", true);
        }
        tag.putString("TemplateId", skyrail$templateId);
        tag.putLong("EmptySince", skyrail$emptySince);
        callback.getReturnValue().put("skyrail_on_call", tag);
    }

    @Inject(method = "read", at = @At("RETURN"))
    private static void skyrail$load(CompoundTag tag, HolderLookup.Provider registries,
                                   Map<UUID, TrackGraph> trackNetworks, DimensionPalette dimensions,
                                   CallbackInfoReturnable<Train> callback) {
        CompoundTag skyrailTag = tag.getCompound("skyrail_on_call");
        ResourceLocation dimension = ResourceLocation.tryParse(skyrailTag.getString("Dimension"));
        TemporaryTrain data = (TemporaryTrain) callback.getReturnValue();
        data.skyrail$templateId(skyrailTag.getString("TemplateId"));
        if (skyrailTag.hasUUID("Claimant")) {
            data.skyrail$claimant(skyrailTag.getUUID("Claimant"));
            data.skyrail$cruisePreferences(Math.clamp(skyrailTag.getInt("StationStopSeconds"), 0,
                com.xkmxz.skyrail_on_call.config.Config.MAX_STATION_STOP_SECONDS), skyrailTag.getBoolean("SkipStations"),
                skyrailTag.getBoolean("ReverseCruise"));
        } else if (dimension != null && skyrailTag.contains("Sign", Tag.TAG_LONG)) {
            data.skyrail$station(GlobalPos.of(ResourceKey.create(Registries.DIMENSION, dimension),
                BlockPos.of(skyrailTag.getLong("Sign"))));
            if (skyrailTag.contains("Occupancy", Tag.TAG_COMPOUND))
                data.skyrail$occupancy(StationOccupancy.load(skyrailTag.getCompound("Occupancy")));
            if (skyrailTag.contains("Journey", Tag.TAG_COMPOUND)) {
                data.skyrail$journey(JourneyState.load(skyrailTag.getCompound("Journey")));
            }
        } else if (skyrailTag.getBoolean("CommandSpawned")) {
            data.skyrail$markCommandSpawned();
        }
        if (data.skyrail$station() != null || data.skyrail$commandSpawned()) {
            data.skyrail$emptySince(skyrailTag.contains("EmptySince", Tag.TAG_LONG) ? skyrailTag.getLong("EmptySince") : -1);
        }
    }
}
