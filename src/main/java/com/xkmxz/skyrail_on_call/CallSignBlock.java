package com.xkmxz.skyrail_on_call;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;

final class CallSignBlock extends Block implements EntityBlock {
    private static final MapCodec<CallSignBlock> CODEC = simpleCodec(CallSignBlock::new);

    CallSignBlock(Properties properties) {
        super(properties);
    }

    @Override
    protected MapCodec<CallSignBlock> codec() {
        return CODEC;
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
                    ? TemporaryTrains.call(server, caller, sign) : "unbound";
            }
            caller.displayClientMessage(Component.translatable("skyrail_on_call." + result), true);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }
}
