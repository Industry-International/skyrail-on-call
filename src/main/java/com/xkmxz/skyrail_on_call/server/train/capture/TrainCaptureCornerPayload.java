package com.xkmxz.skyrail_on_call.server.train.capture;

import com.xkmxz.skyrail_on_call.Skyrail_on_call;
import com.xkmxz.skyrail_on_call.server.train.runtime.NetworkTraffic.Channel;
import com.xkmxz.skyrail_on_call.item.SkyrailItems;
import com.xkmxz.skyrail_on_call.item.TrainCollectorItem;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

import javax.annotation.Nonnull;

public record TrainCaptureCornerPayload(boolean offhand) implements CustomPacketPayload {
    private static final Type<TrainCaptureCornerPayload> TYPE =
        new Type<>(ResourceLocation.fromNamespaceAndPath(Skyrail_on_call.ID, "train_capture_corner"));
    private static final StreamCodec<RegistryFriendlyByteBuf, TrainCaptureCornerPayload> CODEC = StreamCodec.composite(
        ByteBufCodecs.BOOL, TrainCaptureCornerPayload::offhand,
        TrainCaptureCornerPayload::new);

    public static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("1").playToServer(TYPE, Channel.CAPTURE_CORNER.measure(CODEC), (payload, context) -> {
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
