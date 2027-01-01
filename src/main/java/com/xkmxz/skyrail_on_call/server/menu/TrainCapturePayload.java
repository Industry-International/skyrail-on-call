package com.xkmxz.skyrail_on_call.server.menu;

import com.xkmxz.skyrail_on_call.Skyrail_on_call;
import com.xkmxz.skyrail_on_call.server.train.runtime.NetworkTraffic.Channel;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

import javax.annotation.Nonnull;

public record TrainCapturePayload(int menuId, int selected, String id, String pack) implements CustomPacketPayload {
    private static final Type<TrainCapturePayload> TYPE =
        new Type<>(ResourceLocation.fromNamespaceAndPath(Skyrail_on_call.ID, "train_capture"));
    private static final StreamCodec<RegistryFriendlyByteBuf, TrainCapturePayload> CODEC = StreamCodec.composite(
        ByteBufCodecs.VAR_INT, TrainCapturePayload::menuId,
        ByteBufCodecs.VAR_INT, TrainCapturePayload::selected,
        ByteBufCodecs.stringUtf8(64), TrainCapturePayload::id,
        ByteBufCodecs.stringUtf8(64), TrainCapturePayload::pack,
        TrainCapturePayload::new);

    public static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("1").playToServer(TYPE, Channel.CAPTURE.measure(CODEC), (payload, context) -> {
            if (context.player() instanceof ServerPlayer player
                && player.containerMenu instanceof TrainCaptureMenu menu && menu.containerId == payload.menuId()) {
                if (payload.selected() == -1) menu.save(player, payload.id(), payload.pack());
                else menu.select(player, payload.selected());
            }
        });
    }

    @Override
    @Nonnull
    public Type<TrainCapturePayload> type() {
        return TYPE;
    }
}
