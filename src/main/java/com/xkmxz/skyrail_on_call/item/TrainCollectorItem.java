package com.xkmxz.skyrail_on_call.item;

import com.xkmxz.skyrail_on_call.server.train.capture.TrainCapture;
import java.util.List;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.HitResult;

public final class TrainCollectorItem extends Item {
    private static final String CORNER = "CollectorCorner";
    private static final String DIMENSION = "CollectorDimension";

    public TrainCollectorItem(Properties properties) {
        super(properties);
    }

    @Override
    public void appendHoverText(@Nonnull ItemStack stack, @Nonnull TooltipContext context,
                                @Nonnull List<Component> tooltip, @Nonnull TooltipFlag flag) {
        tooltip.add(TrainCapture.label("air_tooltip"));
    }

    @Nullable
    public static BlockPos corner(ItemStack stack, Level level) {
        var tag = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
        return tag.contains(CORNER, Tag.TAG_LONG) && tag.getString(DIMENSION).equals(level.dimension().location().toString())
            ? BlockPos.of(tag.getLong(CORNER)) : null;
    }

    @Nullable
    public static BlockPos airCorner(Player player) {
        return airCorner(player, player.blockInteractionRange());
    }

    @Nullable
    static BlockPos airCorner(Player player, double distance) {
        var eye = player.getEyePosition();
        var direction = player.getLookAngle();
        var end = eye.add(direction.scale(distance));
        //noinspection resource
        var level = player.level();
        var hit = level.clip(new ClipContext(eye, end, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
        var pos = hit.getType() == HitResult.Type.MISS ? BlockPos.containing(end)
            : hit.getBlockPos().relative(hit.getDirection());
        return !level.isOutsideBuildHeight(pos) && level.getBlockState(pos).isAir() ? pos : null;
    }

    @Override
    @Nonnull
    public InteractionResult onItemUseFirst(@Nonnull ItemStack stack, @Nonnull UseOnContext context) {
        var level = context.getLevel();
        if (context.getPlayer() instanceof ServerPlayer player) {
            return markCorner(player, stack, context.getClickedPos());
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    public static InteractionResult markCorner(ServerPlayer player, ItemStack stack, @Nullable BlockPos position) {
        if (!TrainCapture.allowed(player)) {
            player.displayClientMessage(TrainCapture.label("permission"), true);
            return InteractionResult.FAIL;
        }
        if (position == null) {
            player.displayClientMessage(TrainCapture.label("air_unavailable"), true);
            return InteractionResult.FAIL;
        }
        var level = player.serverLevel();
        BlockPos first = player.isShiftKeyDown() ? null : corner(stack, level);
        if (first == null) {
            CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> {
                tag.putLong(CORNER, position.asLong());
                tag.putString(DIMENSION, level.dimension().location().toString());
            });
            player.displayClientMessage(TrainCapture.label("corner", position.toShortString()), true);
        } else {
            CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> {
                tag.remove(CORNER);
                tag.remove(DIMENSION);
            });
            TrainCapture.select(player, first, position);
        }
        return InteractionResult.CONSUME;
    }
}
