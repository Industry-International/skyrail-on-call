package com.xkmxz.skyrail_on_call.server.worldgen;

import com.hxzhitang.tongdarailway.railway.CloudLines.Station;
import com.hxzhitang.tongdarailway.structure.StationTemplate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

public final class StationCallSigns {
    public static void place(WorldGenLevel level, ChunkPos chunk, Station station) {
        BlockPos pos = platformPosition(station);
        if (pos != null) {
            GeneratedCallSigns.place(level, chunk, pos, station.track());
        }
    }

    private static BlockPos platformPosition(Station station) {
        BlockPos track = station.track();
        boolean eastWest = station.side() % 2 == 0;
        Direction along = eastWest ? Direction.EAST : Direction.SOUTH;
        Direction across = eastWest ? Direction.SOUTH : Direction.EAST;
        int cross = eastWest ? track.getZ() : track.getX();
        int min = eastWest ? station.min().getZ() : station.min().getX();
        int max = eastWest ? station.maxZ() : station.maxX();
        Direction inward = max - cross >= cross - min ? across : across.getOpposite();
        for (int step = 0; step <= 6; step++) {
            int alongOffset = (step + 1) / 2 * (step % 2 == 0 ? 1 : -1);
            BlockPos beside = track.relative(along, alongOffset);
            for (int distance = 2; distance <= 4; distance++) {
                for (Direction side : new Direction[] {inward, inward.getOpposite()}) {
                    BlockPos pos = beside.relative(side, distance);
                    if (isPlatform(station, pos)) {
                        return pos;
                    }
                }
            }
        }
        return null;
    }

    private static boolean isPlatform(Station station, BlockPos pos) {
        if (pos.getX() < station.min().getX() || pos.getX() > station.maxX()
            || pos.getZ() < station.min().getZ() || pos.getZ() > station.maxZ()) {
            return false;
        }
        BlockState floor = templateState(station, pos.below());
        // 保留 1.21.1 的固体判定，避免改变站点生成位置。
        @SuppressWarnings("deprecation")
        boolean hasFloor = station.base() == pos.getY() // 通达铁路在模板底层下铺设磨制安山岩。
            || (!isEmpty(floor) && floor.isSolid());
        return hasFloor && isEmpty(templateState(station, pos)) && isEmpty(templateState(station, pos.above()));
    }

    private static BlockState templateState(Station station, BlockPos pos) {
        StationTemplate template = station.t();
        int centerX = template.getWidth() / 2;
        int centerZ = template.getDepth() / 2;
        return template.getBlockState(
            pos.getX() - station.min().getX() - centerX,
            pos.getY() - station.base() - template.getBeardifierGroundLevelDelta(),
            pos.getZ() - station.min().getZ() - centerZ);
    }

    private static boolean isEmpty(BlockState state) {
        return state == null || state.isAir() || state.is(Blocks.STRUCTURE_VOID);
    }

    private StationCallSigns() {
    }
}
