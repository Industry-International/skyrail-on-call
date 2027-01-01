package com.xkmxz.skyrail_on_call.mixin.create;

import com.simibubi.create.content.trains.station.StationBlock;
import com.xkmxz.skyrail_on_call.server.callsign.StationBindings;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@SuppressWarnings("unused")
@Mixin(value = StationBlock.class, remap = false)
abstract class StationRemovalMixin {
    @Inject(method = "onRemove", at = @At("HEAD"))
    private void skyrail$removeLink(BlockState state, Level worldIn, BlockPos pos, BlockState newState,
                                    boolean isMoving, CallbackInfo callback) {
        if (worldIn instanceof ServerLevel server && !state.is(newState.getBlock())) {
            StationBindings.get(server).remove(server, pos);
        }
    }
}
