package com.xkmxz.skyrail_on_call.server.menu;

import com.xkmxz.skyrail_on_call.Skyrail_on_call;
import com.xkmxz.skyrail_on_call.server.train.runtime.NetworkTraffic.Channel;
import com.xkmxz.skyrail_on_call.config.Config;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

import javax.annotation.Nonnull;

public record TrainSettingsPayload(int menuId, int seconds, boolean skip, boolean reverse) implements CustomPacketPayload {
    private static final Type<TrainSettingsPayload> TYPE =
        new Type<>(ResourceLocation.fromNamespaceAndPath(Skyrail_on_call.ID, "train_settings"));
    private static final StreamCodec<RegistryFriendlyByteBuf, TrainSettingsPayload> CODEC = StreamCodec.composite(
        ByteBufCodecs.VAR_INT, TrainSettingsPayload::menuId,
        ByteBufCodecs.VAR_INT, TrainSettingsPayload::seconds,
        ByteBufCodecs.BOOL, TrainSettingsPayload::skip,
        ByteBufCodecs.BOOL, TrainSettingsPayload::reverse,
        TrainSettingsPayload::new);

    public static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("2").playToServer(TYPE, Channel.SETTINGS.measure(CODEC), (payload, context) -> {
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
