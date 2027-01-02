package com.xkmxz.skyrail_on_call.mixin.create;

import com.simibubi.create.content.trains.entity.Train;
import com.simibubi.create.content.trains.entity.TrainRelocator;
import com.simibubi.create.content.trains.track.BezierTrackPointLocation;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainChange;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainRuntime;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@SuppressWarnings("unused")
@Mixin(value = TrainRelocator.class, remap = false)
abstract class TrainRelocatorMixin {
    // 只有实际重定位会在更新全部轮对后重新计算占用区段。
    @Inject(method = "relocate", at = @At(value = "INVOKE",
        target = "Lcom/simibubi/create/content/trains/entity/Train;collectInitiallyOccupiedSignalBlocks()V",
        shift = At.Shift.AFTER))
    private static void skyrail$relocated(Train train, Level level, BlockPos pos, BezierTrackPointLocation bezier,
            boolean bezierDirection, Vec3 lookAngle, boolean simulate, CallbackInfoReturnable<Boolean> callback) {
        if (level.isClientSide) return;
        TrainRuntime.changed(train, TrainChange.POSITION);
        TrainRuntime.changed(train, TrainChange.PROTECTION);
        TrainRuntime.changed(train, TrainChange.SIGNAL);
    }
}
