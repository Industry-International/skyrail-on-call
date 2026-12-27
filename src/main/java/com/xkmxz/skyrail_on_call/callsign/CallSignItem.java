package com.xkmxz.skyrail_on_call.callsign;

import com.simibubi.create.content.trains.track.ITrackBlock;
import com.xkmxz.skyrail_on_call.train.TemporaryTrains;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

final class CallSignItem extends BlockItem {
    private static final String SELECTION = "SkyrailSelection";

    CallSignItem(Block block, Properties properties) {
        super(block, properties);
    }

    @Override
    public InteractionResult onItemUseFirst(ItemStack stack, UseOnContext context) {
        Level level = context.getLevel();
        BlockPos track = context.getClickedPos();
        if (!(level.getBlockState(track).getBlock() instanceof ITrackBlock)) {
            return InteractionResult.PASS;
        }
        Player player = context.getPlayer();
        if (level instanceof ServerLevel && player != null) {
            if (!player.canInteractWithBlock(track, 0)) {
                return InteractionResult.FAIL;
            }
            CompoundTag target = new CompoundTag();
            target.putString("Dimension", level.dimension().location().toString());
            target.putLong("Track", track.asLong());
            CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> tag.put(SELECTION, target));
            player.displayClientMessage(Component.translatable("skyrail_on_call.track_selected", track.toShortString()), true);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    public InteractionResult place(BlockPlaceContext context) {
        ItemStack stack = context.getItemInHand();
        CompoundTag target = selection(stack);
        if (context.getLevel() instanceof ServerLevel level && target.contains("Track", Tag.TAG_LONG)) {
            BlockPos track = BlockPos.of(target.getLong("Track"));
            BlockPos sign = context.getClickedPos();
            int limit = CallSignCommands.MAX_BIND_DISTANCE;
            if (!target.getString("Dimension").equals(level.dimension().location().toString())
                || sign.distSqr(track) > limit * limit) {
                return reject(context, "selection_out_of_range");
            }
            if (TemporaryTrains.hasTrain(level, sign)) {
                return reject(context, "already_called");
            }
            if (!TemporaryTrains.canPlaceOnTrack(level, track)) {
                return reject(context, "invalid_track");
            }
        }
        return super.place(context);
    }

    @Override
    protected boolean updateCustomBlockEntityTag(BlockPos pos, Level level, Player player, ItemStack stack, BlockState state) {
        boolean updated = super.updateCustomBlockEntityTag(pos, level, player, stack, state);
        CompoundTag target = selection(stack);
        if (level instanceof ServerLevel && target.contains("Track", Tag.TAG_LONG)
            && level.getBlockEntity(pos) instanceof CallSignEntity sign) {
            BlockPos track = BlockPos.of(target.getLong("Track"));
            sign.bind(track);
            if (player != null) {
                player.displayClientMessage(Component.translatable("skyrail_on_call.bound", track.toShortString()), true);
            }
            return true;
        }
        return updated;
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        super.appendHoverText(stack, context, tooltip, flag);
        CompoundTag target = selection(stack);
        if (target.contains("Track", Tag.TAG_LONG)) {
            tooltip.add(Component.translatable("skyrail_on_call.selection_tooltip",
                BlockPos.of(target.getLong("Track")).toShortString(), target.getString("Dimension")));
        } else {
            tooltip.add(Component.translatable("skyrail_on_call.auto_track_hint"));
        }
    }

    private static CompoundTag selection(ItemStack stack) {
        return stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag().getCompound(SELECTION);
    }

    private static InteractionResult reject(BlockPlaceContext context, String reason) {
        Player player = context.getPlayer();
        if (player != null) {
            player.displayClientMessage(Component.translatable("skyrail_on_call." + reason), true);
        }
        return InteractionResult.FAIL;
    }
}
