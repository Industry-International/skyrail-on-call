package com.xkmxz.skyrail_on_call.block;

import com.mojang.serialization.MapCodec;
import com.simibubi.create.AllBlocks;
import com.xkmxz.skyrail_on_call.block.entity.CallSignEntity;
import com.xkmxz.skyrail_on_call.server.callsign.CallSignActions;
import com.xkmxz.skyrail_on_call.server.callsign.StationBindings;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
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

    @Override
    protected void onRemove(@Nonnull BlockState state, @Nonnull Level level, @Nonnull BlockPos pos, @Nonnull BlockState next, boolean moving) {
        if (level instanceof ServerLevel server && !state.is(next.getBlock())) {
            StationBindings.get(server).remove(server, pos);
        }
        super.onRemove(state, level, pos, next, moving);
    }

    CallSignBlock(Properties properties) {
        super(properties);
    }

    @Override
    @Nonnull
    protected MapCodec<CallSignBlock> codec() {
        return CODEC;
    }

    @Override
    @Nonnull
    protected VoxelShape getShape(@Nonnull BlockState state, @Nonnull BlockGetter level, @Nonnull BlockPos pos,
                                  @Nonnull CollisionContext context) {
        return SHAPE;
    }

    @Override
    @Nonnull
    public CallSignEntity newBlockEntity(@Nonnull BlockPos pos, @Nonnull BlockState state) {
        return new CallSignEntity(pos, state);
    }

    @Override
    public void setPlacedBy(@Nonnull Level level, @Nonnull BlockPos pos, @Nonnull BlockState state,
                            @Nullable LivingEntity placer, @Nonnull ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        if (level instanceof ServerLevel server && server.getBlockEntity(pos) instanceof CallSignEntity sign) {
            CallSignActions.initializePlacement(server, sign, placer instanceof Player player ? player : null);
        }
    }

    @Override
    @Nonnull
    protected InteractionResult useWithoutItem(@Nonnull BlockState state, @Nonnull Level level, @Nonnull BlockPos pos,
                                                @Nonnull Player player, @Nonnull BlockHitResult hit) {
        if (player.getMainHandItem().is(AllBlocks.DISPLAY_LINK.asItem())) return InteractionResult.PASS;
        if (level instanceof ServerLevel server && player instanceof ServerPlayer caller) {
            CallSignActions.open(server, caller, pos);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }
}
