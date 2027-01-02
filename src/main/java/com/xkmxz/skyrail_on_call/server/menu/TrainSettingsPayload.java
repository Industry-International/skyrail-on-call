package com.xkmxz.skyrail_on_call.server.menu;

import com.xkmxz.skyrail_on_call.network.NetworkProtocol;
import com.xkmxz.skyrail_on_call.network.NetworkRegistry;
import com.xkmxz.skyrail_on_call.config.Config;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;

import javax.annotation.Nonnull;

public record TrainSettingsPayload(int menuId, int seconds, boolean skip, boolean reverse) implements CustomPacketPayload {
    private static final Type<TrainSettingsPayload> TYPE =
        NetworkProtocol.TRAIN_SETTINGS.type();
    private static final StreamCodec<RegistryFriendlyByteBuf, TrainSettingsPayload> CODEC = StreamCodec.composite(
        ByteBufCodecs.VAR_INT, TrainSettingsPayload::menuId,
        ByteBufCodecs.VAR_INT, TrainSettingsPayload::seconds,
        ByteBufCodecs.BOOL, TrainSettingsPayload::skip,
        ByteBufCodecs.BOOL, TrainSettingsPayload::reverse,
        TrainSettingsPayload::new);

    public static void register(NetworkRegistry registry) {
        registry.bind(TYPE, CODEC, (payload, context) -> {
            if (context.player() instanceof ServerPlayer player && player.containerMenu instanceof TrainSettingsMenu menu
                && menu.containerId == payload.menuId() && payload.seconds() >= 1
                && payload.seconds() <= Config.MAX_STATION_STOP_SECONDS) {
                menu.apply(player, payload.seconds(), payload.skip(), payload.reverse());
            }
        });
    }

    @Override
    @Nonnull
    public Type<TrainSettingsPayload> type() {
        return TYPE;
    }
}
