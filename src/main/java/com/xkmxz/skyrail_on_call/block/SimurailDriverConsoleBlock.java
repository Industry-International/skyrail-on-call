package com.xkmxz.skyrail_on_call.block;

import com.mojang.serialization.MapCodec;
import com.xkmxz.skyrail_on_call.server.train.lifecycle.PhysicsTrainIdentity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.fml.ModList;

final class SimurailDriverConsoleBlock extends HorizontalDirectionalBlock {
    private static final MapCodec<SimurailDriverConsoleBlock> CODEC = simpleCodec(SimurailDriverConsoleBlock::new);
    private static final VoxelShape NORTH_SOUTH = box(1, 0, 2, 15, 12.1, 14);
    private static final VoxelShape EAST_WEST = box(2, 0, 1, 14, 12.1, 15);

    SimurailDriverConsoleBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.NORTH));
    }

    @Override
    protected MapCodec<SimurailDriverConsoleBlock> codec() {
        return CODEC;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState().setValue(FACING, context.getHorizontalDirection().getOpposite());
    }

    @Override
    protected BlockState rotate(BlockState state, Rotation rotation) {
        return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
    }

    @Override
    protected BlockState mirror(BlockState state, Mirror mirror) {
        return state.rotate(mirror.getRotation(state.getValue(FACING)));
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return state.getValue(FACING).getAxis() == Direction.Axis.Z ? NORTH_SOUTH : EAST_WEST;
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player,
                                               BlockHitResult hit) {
        if (level instanceof ServerLevel serverLevel && player instanceof ServerPlayer serverPlayer) {
            var mods = ModList.get();
            String message;
            if (!mods.isLoaded("simurail") || !mods.isLoaded("sable")) {
                message = "skyrail_on_call.command.physics_missing";
            } else {
                message = PhysicsTrainIdentity.contains(serverLevel, pos)
                    ? "skyrail_on_call.physics_console.identified"
                    : "skyrail_on_call.physics_console.unrecognized";
            }
            serverPlayer.displayClientMessage(Component.translatable(message), true);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }
}
