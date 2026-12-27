package com.xkmxz.skyrail_on_call.train.template;

import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

public record TrainTemplate(String name, int bogeySpacing, Map<BlockPos, BlockState> blocks) {
    // 模板以向东为车头方向，x=0 是前转向架。
    public int rearBodyOffset() {
        return Math.min(-bogeySpacing, blocks.keySet().stream().mapToInt(BlockPos::getX).min().orElse(0));
    }

    public int frontBodyOffset() {
        return Math.max(0, blocks.keySet().stream().mapToInt(BlockPos::getX).max().orElse(0));
    }

    public int minTrackOffset() {
        return rearBodyOffset() - 1;
    }

    public int maxTrackOffset() {
        return frontBodyOffset() + 1;
    }

    public AABB space(BlockPos anchor, Direction forward) {
        AABB space = new AABB(anchor).minmax(new AABB(anchor.relative(forward, -bogeySpacing)))
            .expandTowards(0, 3, 0);
        for (BlockPos pos : blocks.keySet()) {
            if (pos.getY() >= 0) {
                space = space.minmax(new AABB(anchor.offset(orient(pos, forward))).expandTowards(0, 1, 0));
            }
        }
        return space;
    }

    public static Rotation rotation(Direction forward) {
        return switch (forward) {
            case SOUTH -> Rotation.CLOCKWISE_90;
            case WEST -> Rotation.CLOCKWISE_180;
            case NORTH -> Rotation.COUNTERCLOCKWISE_90;
            default -> Rotation.NONE;
        };
    }

    public static BlockPos orient(BlockPos pos, Direction forward) {
        return pos.rotate(rotation(forward));
    }

}
