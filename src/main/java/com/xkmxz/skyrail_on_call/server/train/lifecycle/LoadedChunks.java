package com.xkmxz.skyrail_on_call.server.train.lifecycle;

import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.Level;

public final class LoadedChunks {
    private LoadedChunks() {}

    // 与旧 hasChunkAt 一致，只检查 X/Z，不请求加载区块或检查建筑高度。
    public static boolean hasLoadedChunk(Level level, BlockPos pos) {
        return level.getChunkSource().hasChunk(
            SectionPos.blockToSectionCoord(pos.getX()), SectionPos.blockToSectionCoord(pos.getZ()));
    }
}
