package com.xkmxz.skyrail_on_call.item;

import com.simibubi.create.content.trains.station.StationBlockEntity;
import com.simibubi.create.content.trains.track.ITrackBlock;
import com.xkmxz.skyrail_on_call.server.callsign.BindingActions;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import com.xkmxz.skyrail_on_call.block.entity.CallSignEntity;
import com.xkmxz.skyrail_on_call.server.callsign.CallSignActions;
import java.util.List;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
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

public final class CallSignItem extends BlockItem {
    public static final String SELECTION = "SkyrailSelection";

    public CallSignItem(Block block, Properties properties) {
        super(block, properties);
    }

    @Override
    @Nonnull
    public InteractionResult onItemUseFirst(@Nonnull ItemStack stack, @Nonnull UseOnContext context) {
        Level level = context.getLevel();
        BlockPos track = context.getClickedPos();
        if (context.getPlayer() != null && context.getPlayer().isShiftKeyDown()) {
            var endpoint = level.getBlockEntity(track);
            if (endpoint instanceof CallSignEntity || endpoint instanceof StationBlockEntity) {
                if (context.getPlayer() instanceof ServerPlayer player) BindingActions.click(player, endpoint);
                return InteractionResult.sidedSuccess(level.isClientSide);
            }
        }
        if (!(level.getBlockState(track).getBlock() instanceof ITrackBlock)) {
            return InteractionResult.PASS;
        }
        Player player = context.getPlayer();
        if (level instanceof ServerLevel server && player != null) {
            if (!CallSignActions.selectTrack(server, player, stack, track)) {
                return InteractionResult.FAIL;
            }
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    @Nonnull
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        if (player.isShiftKeyDown()) {
            if (player instanceof ServerPlayer server) BindingActions.cancel(server);
            return InteractionResultHolder.sidedSuccess(player.getItemInHand(hand), level.isClientSide);
        }
        return super.use(level, player, hand);
    }

    @Override
    @Nonnull
    public InteractionResult place(@Nonnull BlockPlaceContext context) {
        ItemStack stack = context.getItemInHand();
        CompoundTag target = selection(stack);
        if (context.getLevel() instanceof ServerLevel level && target.contains("Track", Tag.TAG_LONG)) {
            String failure = CallSignActions.validatePlacement(level, context.getClickedPos(), target);
            if (failure != null) {
                return reject(context, failure);
            }
        }
        return super.place(context);
    }

    @Override
    protected boolean updateCustomBlockEntityTag(@Nonnull BlockPos pos, @Nonnull Level level, @Nullable Player player,
                                                  @Nonnull ItemStack stack, @Nonnull BlockState state) {
        boolean updated = super.updateCustomBlockEntityTag(pos, level, player, stack, state);
        CompoundTag target = selection(stack);
        if (level instanceof ServerLevel && target.contains("Track", Tag.TAG_LONG)
            && level.getBlockEntity(pos) instanceof CallSignEntity sign) {
            CallSignActions.bindSelection(sign, player, BlockPos.of(target.getLong("Track")));
            return true;
        }
        return updated;
    }

    @Override
    public void appendHoverText(@Nonnull ItemStack stack, @Nonnull TooltipContext context,
                                @Nonnull List<Component> tooltip, @Nonnull TooltipFlag flag) {
        super.appendHoverText(stack, context, tooltip, flag);
        tooltip.add(BindingActions.text("hint"));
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
