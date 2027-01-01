package com.xkmxz.skyrail_on_call.server.train.lifecycle;

import com.xkmxz.skyrail_on_call.Skyrail_on_call;
import com.xkmxz.skyrail_on_call.server.train.runtime.NetworkTraffic.Channel;
import com.xkmxz.skyrail_on_call.item.SkyrailItems;
import com.xkmxz.skyrail_on_call.item.TrainExpansionToolItem;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

import javax.annotation.Nonnull;

public record TrainExpansionCornerPayload(boolean offhand, int distanceOffset) implements CustomPacketPayload {
    private static final Type<TrainExpansionCornerPayload> TYPE =
        new Type<>(ResourceLocation.fromNamespaceAndPath(Skyrail_on_call.ID, "train_expansion_corner"));
    private static final StreamCodec<RegistryFriendlyByteBuf, TrainExpansionCornerPayload> CODEC = StreamCodec.composite(
        ByteBufCodecs.BOOL, TrainExpansionCornerPayload::offhand,
        ByteBufCodecs.VAR_INT, TrainExpansionCornerPayload::distanceOffset,
        TrainExpansionCornerPayload::new);

    public static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("1").playToServer(TYPE, Channel.EXPANSION_CORNER.measure(CODEC), (payload, context) -> {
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
