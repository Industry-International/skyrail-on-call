package com.xkmxz.skyrail_on_call.train;

import com.simibubi.create.AllBlocks;
import com.simibubi.create.content.contraptions.actors.seat.SeatBlock;
import com.simibubi.create.content.trains.bogey.AbstractBogeyBlock;
import com.simibubi.create.content.trains.entity.CarriageContraption;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;
import net.minecraft.world.phys.AABB;
import org.apache.commons.lang3.tuple.Pair;

record TrainTemplate(String name, int bogeySpacing, Map<BlockPos, BlockState> blocks) {
    // 模板以向东为车头方向，x=0 是前转向架。
    int minTrackOffset() {
        return Math.min(-bogeySpacing, blocks.keySet().stream().mapToInt(BlockPos::getX).min().orElseThrow()) - 1;
    }

    int maxTrackOffset() {
        return Math.max(0, blocks.keySet().stream().mapToInt(BlockPos::getX).max().orElseThrow()) + 1;
    }

    AABB space(BlockPos anchor, Direction forward) {
        AABB space = new AABB(anchor).minmax(new AABB(anchor.relative(forward, -bogeySpacing)))
            .expandTowards(0, 3, 0);
        for (BlockPos pos : blocks.keySet()) {
            space = space.minmax(new AABB(anchor.offset(orient(pos, forward))).expandTowards(0, 1, 0));
        }
        return space;
    }

    CarriageContraption contraption(ServerLevel level, Direction forward) {
        return new TemplateContraption(level, forward);
    }

    private static Rotation rotation(Direction forward) {
        return forward == Direction.SOUTH ? Rotation.CLOCKWISE_90 : Rotation.NONE;
    }

    private static BlockPos orient(BlockPos pos, Direction forward) {
        return pos.rotate(rotation(forward));
    }

    private final class TemplateContraption extends CarriageContraption {
        TemplateContraption(ServerLevel level, Direction forward) {
            // Create 的装配方向从前转向架指向后转向架。
            super(forward.getOpposite());
            anchor = BlockPos.ZERO;
            bounds = new AABB(BlockPos.ZERO);
            BlockState bogey = AllBlocks.SMALL_BOGEY.getDefaultState()
                .setValue(AbstractBogeyBlock.AXIS, forward.getAxis());
            add(level, BlockPos.ZERO, bogey);
            add(level, BlockPos.ZERO.relative(forward, -bogeySpacing), bogey);
            TrainTemplate.this.blocks.forEach((position, state) -> {
                BlockPos pos = orient(position, forward);
                add(level, pos, state.rotate(rotation(forward)));
                if (state.getBlock() instanceof SeatBlock) {
                    getSeats().add(pos);
                }
            });
            expandBoundsAroundAxis(Direction.Axis.Y);
        }

        private void add(ServerLevel level, BlockPos pos, BlockState state) {
            addBlock(level, pos, Pair.of(new StructureBlockInfo(pos, state, null), null));
        }
    }
}
