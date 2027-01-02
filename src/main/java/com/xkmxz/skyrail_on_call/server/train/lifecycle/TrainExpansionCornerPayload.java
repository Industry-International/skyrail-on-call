package com.xkmxz.skyrail_on_call.server.train.lifecycle;

import com.xkmxz.skyrail_on_call.network.NetworkProtocol;
import com.xkmxz.skyrail_on_call.network.NetworkRegistry;
import com.xkmxz.skyrail_on_call.item.SkyrailItems;
import com.xkmxz.skyrail_on_call.item.TrainExpansionToolItem;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;

import javax.annotation.Nonnull;

public record TrainExpansionCornerPayload(boolean offhand, int distanceOffset) implements CustomPacketPayload {
    private static final Type<TrainExpansionCornerPayload> TYPE =
        NetworkProtocol.TRAIN_EXPANSION_CORNER.type();
    private static final StreamCodec<RegistryFriendlyByteBuf, TrainExpansionCornerPayload> CODEC = StreamCodec.composite(
        ByteBufCodecs.BOOL, TrainExpansionCornerPayload::offhand,
        ByteBufCodecs.VAR_INT, TrainExpansionCornerPayload::distanceOffset,
        TrainExpansionCornerPayload::new);

    public static void register(NetworkRegistry registry) {
        registry.bind(TYPE, CODEC, (payload, context) -> {
            if (!(context.player() instanceof ServerPlayer player) || player.isSpectator()
                || player.containerMenu != player.inventoryMenu) return;
            var hand = payload.offhand() ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
            var stack = player.getItemInHand(hand);
            if (stack.is(SkyrailItems.TRAIN_EXPANSION_TOOL.get())) {
                TrainExpansionToolItem.selectAirCorner(player, stack, payload.distanceOffset());
            }
        });
    }

    @Override
    @Nonnull
    public Type<TrainExpansionCornerPayload> type() {
        return TYPE;
    }
}
