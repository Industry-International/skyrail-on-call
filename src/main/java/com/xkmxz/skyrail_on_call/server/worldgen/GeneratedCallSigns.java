package com.xkmxz.skyrail_on_call.server.worldgen;

import com.xkmxz.skyrail_on_call.block.CallSigns;
import com.xkmxz.skyrail_on_call.block.entity.CallSignEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;

final class GeneratedCallSigns {
    static void place(WorldGenLevel level, ChunkPos chunk, BlockPos pos, BlockPos track) {
        // 只在牌所在的区块写入，轨道可以位于其他区块。
        if (chunk.equals(new ChunkPos(pos)) && !level.isOutsideBuildHeight(pos)
            && !level.isOutsideBuildHeight(pos.below()) && level.isEmptyBlock(pos)
            && level.getBlockState(pos.below()).isFaceSturdy(level, pos.below(), Direction.UP)
            && level.setBlock(pos, CallSigns.CALL_SIGN.get().defaultBlockState(), Block.UPDATE_CLIENTS)
            && level.getBlockEntity(pos) instanceof CallSignEntity sign) {
            sign.bind(track);
        }
    }

    private GeneratedCallSigns() {}
}
