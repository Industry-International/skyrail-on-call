package com.xkmxz.skyrail_on_call.item;

import com.xkmxz.skyrail_on_call.server.train.capture.TrainCapture;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;

public final class TrainCollectorItem extends Item {
    private static final String CORNER = "CollectorCorner";
    private static final String DIMENSION = "CollectorDimension";

    public TrainCollectorItem(Properties properties) {
        super(properties);
    }

    @Nullable
    public static BlockPos corner(ItemStack stack, Level level) {
        var tag = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
        return tag.contains(CORNER, Tag.TAG_LONG) && tag.getString(DIMENSION).equals(level.dimension().location().toString())
            ? BlockPos.of(tag.getLong(CORNER)) : null;
    }

    @Override
    @Nonnull
    public InteractionResult onItemUseFirst(@Nonnull ItemStack stack, @Nonnull UseOnContext context) {
        var level = context.getLevel();
        if (context.getPlayer() instanceof ServerPlayer player) {
            if (!TrainCapture.allowed(player)) {
                player.displayClientMessage(Component.translatable("skyrail_on_call.capture.permission"), true);
                return InteractionResult.FAIL;
            }
            BlockPos position = context.getClickedPos();
            BlockPos first = player.isShiftKeyDown() ? null : corner(stack, level);
            if (first == null) {
                CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> {
                    tag.putLong(CORNER, position.asLong());
                    tag.putString(DIMENSION, level.dimension().location().toString());
                });
                player.displayClientMessage(Component.translatable("skyrail_on_call.capture.corner", position.toShortString()), true);
            } else {
                CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> {
                    tag.remove(CORNER);
                    tag.remove(DIMENSION);
                });
                TrainCapture.select(player, first, position);
            }
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }
}
