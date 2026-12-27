package com.xkmxz.skyrail_on_call.server.train.lifecycle;

import com.simibubi.create.AllBlocks;
import com.simibubi.create.content.contraptions.actors.seat.SeatBlock;
import com.simibubi.create.content.trains.bogey.AbstractBogeyBlock;
import com.simibubi.create.content.trains.entity.CarriageContraption;
import com.xkmxz.skyrail_on_call.train.template.TrainTemplate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;
import net.minecraft.world.phys.AABB;
import org.apache.commons.lang3.tuple.Pair;

final class TemplateContraptions {
    static CarriageContraption create(TrainTemplate template, ServerLevel level, Direction forward) {
        return new TemplateContraption(template, level, forward);
    }

    private TemplateContraptions() {}

    private static final class TemplateContraption extends CarriageContraption {
        TemplateContraption(TrainTemplate template, ServerLevel level, Direction forward) {
            // Create 的装配方向从前转向架指向后转向架。
            super(forward.getOpposite());
            anchor = BlockPos.ZERO;
            bounds = new AABB(BlockPos.ZERO);
            BlockState bogey = AllBlocks.SMALL_BOGEY.getDefaultState()
                .setValue(AbstractBogeyBlock.AXIS, forward.getAxis());
            add(level, BlockPos.ZERO, bogey);
            add(level, BlockPos.ZERO.relative(forward, -template.bogeySpacing()), bogey);
            template.blocks().forEach((position, state) -> {
                BlockPos pos = TrainTemplate.orient(position, forward);
                add(level, pos, state.rotate(TrainTemplate.rotation(forward)));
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
