package com.xkmxz.skyrail_on_call.server.worldgen;

import com.hxzhitang.tongdarailway.structure.StationTemplate;
import com.simibubi.create.content.trains.track.TrackBlock;
import com.simibubi.create.content.trains.track.TrackShape;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

public final class OfficialStationCallSigns {
    public static void place(WorldGenLevel level, ChunkPos chunk, Vec3 center, StationTemplate station) {
        // 通用版 placeStation 用世界方块坐标减去 0.5，再减去站台中心读取模板。
        BlockPos origin = BlockPos.containing(center).offset(1, 1, 1);
        BlockPos min = origin.offset(-station.getWidth() / 2, -station.getBeardifierGroundLevelDelta(),
            -station.getDepth() / 2);
        BlockPos max = min.offset(station.getWidth() - 1, station.getHeight() - 1, station.getDepth() - 1);
        var chunks = station.getBoundChunks(center);
        BlockPos track = null;
        BlockPos sign = null;
        double bestDistance = Double.POSITIVE_INFINITY;
        for (BlockPos candidate : BlockPos.betweenClosed(min, max)) {
            ChunkPos candidateChunk = new ChunkPos(candidate);
            if (!chunks.contains(candidateChunk)) {
                continue;
            }
            BlockState state = templateState(station, origin, candidate);
            if (state == null || !(state.getBlock() instanceof TrackBlock rail)) {
                continue;
            }
            // 模板直接写入轨道，补上 Create 放轨时安排的轨道图更新。
            if (chunk.equals(candidateChunk) && !level.isOutsideBuildHeight(candidate)
                && level.getBlockState(candidate).is(rail)) {
                level.scheduleTick(candidate.immutable(), rail, 1);
            }
            double distance = candidate.distSqr(origin);
            if (distance >= bestDistance) {
                continue;
            }
            TrackShape shape = state.getValue(TrackBlock.SHAPE);
            Direction across = switch (shape) {
                case XO -> Direction.SOUTH;
                case ZO -> Direction.EAST;
                default -> null;
            };
            if (across == null) {
                continue;
            }
            BlockPos platform = platform(station, origin, candidate, across, min, max, chunks);
            if (platform != null) {
                bestDistance = distance;
                track = candidate.immutable();
                sign = platform;
            }
        }
        if (sign != null) {
            GeneratedCallSigns.place(level, chunk, sign, track);
        }
    }

    private static BlockPos platform(StationTemplate station, BlockPos origin, BlockPos track, Direction across,
                                     BlockPos min, BlockPos max, Set<ChunkPos> chunks) {
        for (int height = 0; height <= 1; height++) {
            for (int distance = 2; distance <= 4; distance++) {
                for (Direction side : new Direction[] {across, across.getOpposite()}) {
                    BlockPos pos = track.above(height).relative(side, distance);
                    if (pos.getX() < min.getX() || pos.getX() > max.getX() || pos.getZ() < min.getZ()
                        || pos.getZ() > max.getZ() || !chunks.contains(new ChunkPos(pos))) {
                        continue;
                    }
                    BlockPos below = pos.below();
                    BlockState floor = templateState(station, origin, below);
                    if (floor != null && floor.isFaceSturdy(EmptyBlockGetter.INSTANCE, below, Direction.UP)
                        && isEmpty(templateState(station, origin, pos))
                        && isEmpty(templateState(station, origin, pos.above()))) {
                        return pos;
                    }
                }
            }
        }
        return null;
    }

    private static BlockState templateState(StationTemplate station, BlockPos origin, BlockPos pos) {
        return station.getBlockState(pos.getX() - origin.getX(), pos.getY() - origin.getY(), pos.getZ() - origin.getZ());
    }

    private static boolean isEmpty(BlockState state) {
        return state == null || state.isAir() || state.is(Blocks.STRUCTURE_VOID);
    }

    private OfficialStationCallSigns() {}
}
