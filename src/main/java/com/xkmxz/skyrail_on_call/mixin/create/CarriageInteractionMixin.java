package com.xkmxz.skyrail_on_call.mixin.create;

import com.simibubi.create.AllItems;
import com.simibubi.create.Create;
import com.simibubi.create.content.contraptions.AbstractContraptionEntity;
import com.simibubi.create.content.trains.entity.CarriageContraptionEntity;
import com.xkmxz.skyrail_on_call.server.menu.ClaimPaymentMenu;
import com.xkmxz.skyrail_on_call.server.train.claim.TrainClaims;
import com.xkmxz.skyrail_on_call.train.state.CarriageClaimAccess;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@SuppressWarnings("unused")
@Mixin(value = AbstractContraptionEntity.class, remap = false)
abstract class CarriageInteractionMixin {
    @Inject(method = "handlePlayerInteraction", at = @At("HEAD"), cancellable = true)
    private void skyrail$openClaimMenu(Player player, BlockPos localPos, Direction side, InteractionHand interactionHand,
                                      CallbackInfoReturnable<Boolean> result) {
        // Mixin 在运行时织入目标类，this 的实际类型由目标类决定。
        //noinspection ConstantValue
        if (!((Object) this instanceof CarriageContraptionEntity carriage) || !player.isShiftKeyDown()
            || player.isSpectator() || interactionHand != InteractionHand.MAIN_HAND
            || AllItems.WRENCH.isIn(player.getItemInHand(interactionHand))) {
            return;
        }
        //noinspection resource
        if (player.level().isClientSide()) {
            if (((CarriageClaimAccess) carriage).skyrail$isClaimable()) {
                result.setReturnValue(true);
            }
            return;
        }
        if (!(player instanceof ServerPlayer serverPlayer) || !player.isAlive()
            || !carriage.isAlive() || carriage.getContraption() == null
            || !carriage.canInteractWithBlock(player, localPos, 0)
            || !carriage.getContraption().getBlocks().containsKey(localPos)) {
            return;
        }
        var train = Create.RAILWAYS.trains.get(carriage.trainId);
        if (TrainClaims.isNearbyTemporary(serverPlayer.serverLevel(), player.position(), train)
            && ClaimPaymentMenu.open(serverPlayer, train) != 0) {
            result.setReturnValue(true);
        }
    }
}
