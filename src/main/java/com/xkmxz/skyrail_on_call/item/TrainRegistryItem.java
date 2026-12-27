package com.xkmxz.skyrail_on_call.item;

import com.xkmxz.skyrail_on_call.server.menu.ClaimMenu;
import javax.annotation.Nonnull;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

public final class TrainRegistryItem extends Item {
    private final boolean admin;

    public TrainRegistryItem(Properties properties, boolean admin) {
        super(properties);
        this.admin = admin;
    }

    @Override
    @Nonnull
    public InteractionResultHolder<ItemStack> use(@Nonnull Level level, @Nonnull Player player,
                                                   @Nonnull InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (player instanceof ServerPlayer serverPlayer) {
            if (admin && !serverPlayer.hasPermissions(2)) {
                serverPlayer.displayClientMessage(
                    Component.translatable("skyrail_on_call.claim.admin_required"), true);
                return InteractionResultHolder.fail(stack);
            }
            if (ClaimMenu.open(serverPlayer, admin, "") == 0) {
                return InteractionResultHolder.fail(stack);
            }
        }
        return InteractionResultHolder.sidedSuccess(stack, level.isClientSide);
    }
}
