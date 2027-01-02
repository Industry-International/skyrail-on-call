package com.xkmxz.skyrail_on_call.server.train.capture;

import com.xkmxz.skyrail_on_call.network.NetworkProtocol;
import com.xkmxz.skyrail_on_call.network.NetworkRegistry;
import com.xkmxz.skyrail_on_call.item.SkyrailItems;
import com.xkmxz.skyrail_on_call.item.TrainCollectorItem;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;

import javax.annotation.Nonnull;

public record TrainCaptureCornerPayload(boolean offhand) implements CustomPacketPayload {
    private static final Type<TrainCaptureCornerPayload> TYPE =
        NetworkProtocol.TRAIN_CAPTURE_CORNER.type();
    private static final StreamCodec<RegistryFriendlyByteBuf, TrainCaptureCornerPayload> CODEC = StreamCodec.composite(
        ByteBufCodecs.BOOL, TrainCaptureCornerPayload::offhand,
        TrainCaptureCornerPayload::new);

    public static void register(NetworkRegistry registry) {
        registry.bind(TYPE, CODEC, (payload, context) -> {
            if (!(context.player() instanceof ServerPlayer player) || player.isSpectator()
                || player.containerMenu != player.inventoryMenu) return;
            var hand = payload.offhand() ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
            var stack = player.getItemInHand(hand);
            if (stack.is(SkyrailItems.TRAIN_COLLECTOR.get())) {
                TrainCollectorItem.markCorner(player, stack, TrainCollectorItem.airCorner(player));
            }
        });
    }

    @Override
    @Nonnull
    public Type<TrainCaptureCornerPayload> type() {
        return TYPE;
    }
}
