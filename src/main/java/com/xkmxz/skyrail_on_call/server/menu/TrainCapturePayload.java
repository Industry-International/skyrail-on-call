package com.xkmxz.skyrail_on_call.server.menu;

import com.xkmxz.skyrail_on_call.network.NetworkProtocol;
import com.xkmxz.skyrail_on_call.network.NetworkRegistry;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;

import javax.annotation.Nonnull;

public record TrainCapturePayload(int menuId, int selected, String id, String pack) implements CustomPacketPayload {
    private static final Type<TrainCapturePayload> TYPE =
        NetworkProtocol.TRAIN_CAPTURE.type();
    private static final StreamCodec<RegistryFriendlyByteBuf, TrainCapturePayload> CODEC = StreamCodec.composite(
        ByteBufCodecs.VAR_INT, TrainCapturePayload::menuId,
        ByteBufCodecs.VAR_INT, TrainCapturePayload::selected,
        ByteBufCodecs.stringUtf8(64), TrainCapturePayload::id,
        ByteBufCodecs.stringUtf8(64), TrainCapturePayload::pack,
        TrainCapturePayload::new);

    public static void register(NetworkRegistry registry) {
        registry.bind(TYPE, CODEC, (payload, context) -> {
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
