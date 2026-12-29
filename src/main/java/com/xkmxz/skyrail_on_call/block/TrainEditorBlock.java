package com.xkmxz.skyrail_on_call.block;

import com.mojang.serialization.MapCodec;
import com.xkmxz.skyrail_on_call.block.entity.TrainEditorEntity;
import com.xkmxz.skyrail_on_call.item.SkyrailItems;
import com.xkmxz.skyrail_on_call.server.train.lifecycle.TrainEditing;
import net.minecraft.core.BlockPos;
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

final class TrainEditorBlock extends Block implements EntityBlock {
    private static final MapCodec<TrainEditorBlock> CODEC = simpleCodec(TrainEditorBlock::new);

    TrainEditorBlock(Properties properties) {
        super(properties);
    }

    @Override
    protected MapCodec<TrainEditorBlock> codec() {
        return CODEC;
    }

    @Override
    public TrainEditorEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new TrainEditorEntity(pos, state);
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player,
                                               BlockHitResult hit) {
        if (player.getOffhandItem().is(SkyrailItems.TRAIN_EXPANSION_TOOL.get())) return InteractionResult.PASS;
        if (level instanceof ServerLevel server && player instanceof ServerPlayer caller
            && level.getBlockEntity(pos) instanceof TrainEditorEntity editor) {
            TrainEditing.use(server, caller, editor);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    protected float getDestroyProgress(BlockState state, Player player, BlockGetter level, BlockPos pos) {
        if (level.getBlockEntity(pos) instanceof TrainEditorEntity editor && editor.active()) return 0;
        return super.getDestroyProgress(state, player, level, pos);
    }

    @Override
    public boolean onDestroyedByPlayer(BlockState state, Level level, BlockPos pos, Player player,
                                       boolean willHarvest, net.minecraft.world.level.material.FluidState fluid) {
        if (level.getBlockEntity(pos) instanceof TrainEditorEntity editor && editor.active()) return false;
        return super.onDestroyedByPlayer(state, level, pos, player, willHarvest, fluid);
    }
}
