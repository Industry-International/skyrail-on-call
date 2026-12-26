package com.xkmxz.skyrail_on_call.callsign;

import com.mojang.serialization.MapCodec;
import com.xkmxz.skyrail_on_call.train.TemporaryTrains;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

final class CallSignBlock extends Block implements EntityBlock {
    private static final MapCodec<CallSignBlock> CODEC = simpleCodec(CallSignBlock::new);
    private static final VoxelShape SHAPE = Shapes.or(
        Block.box(3, 0, 3, 13, 2, 13),
        Block.box(4, 2, 4, 12, 3, 12),
        Block.box(6, 3, 6, 10, 9, 10),
        Block.box(5.5, 6, 5.5, 10.5, 7, 10.5),
        Block.box(5, 8, 5, 11, 9, 11),
        Block.box(3, 9, 3, 13, 15, 13),
        Block.box(2.5, 15, 2.5, 13.5, 16, 13.5)
    );

    CallSignBlock(Properties properties) {
        super(properties);
    }

    @Override
    protected MapCodec<CallSignBlock> codec() {
        return CODEC;
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return SHAPE;
    }

    @Override
    public CallSignEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new CallSignEntity(pos, state);
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player,
                                                BlockHitResult hit) {
        if (level instanceof ServerLevel server && player instanceof ServerPlayer caller) {
            String result = "too_far";
            if (caller.canInteractWithBlock(pos, 0) && pos.closerToCenterThan(caller.getEyePosition(), 6)) {
                result = level.getBlockEntity(pos) instanceof CallSignEntity sign
                    ? TemporaryTrains.call(server, caller, pos, sign.track()) : "unbound";
            }
            caller.displayClientMessage(Component.translatable("skyrail_on_call." + result), true);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }
}
