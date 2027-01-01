package com.xkmxz.skyrail_on_call.server.train.network;

import com.xkmxz.skyrail_on_call.Skyrail_on_call;
import com.xkmxz.skyrail_on_call.server.train.runtime.NetworkTraffic.Channel;
import com.xkmxz.skyrail_on_call.server.menu.TrainSettingsMenu;
import com.xkmxz.skyrail_on_call.server.train.driving.DriverCruise;
import com.xkmxz.skyrail_on_call.server.train.journey.StationStops;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

import javax.annotation.Nonnull;

public record StationInputPayload(int entityId, boolean settings) implements CustomPacketPayload {
    private static final Type<StationInputPayload> TYPE =
        new Type<>(ResourceLocation.fromNamespaceAndPath(Skyrail_on_call.ID, "station_input"));
    private static final StreamCodec<RegistryFriendlyByteBuf, StationInputPayload> CODEC = StreamCodec.composite(
        ByteBufCodecs.VAR_INT, StationInputPayload::entityId,
        ByteBufCodecs.BOOL, StationInputPayload::settings,
        StationInputPayload::new);

    public static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("1").playToServer(TYPE, Channel.STATION.measure(CODEC), (payload, context) -> {
            if (context.player() instanceof ServerPlayer player) {
                var train = DriverCruise.inputTrain(player, payload.entityId());
                if (train != null) {
                    if (payload.settings()) {
                        TrainSettingsMenu.open(player, train);
                    } else {
                        StationStops.skip(player, train);
                    }
                }
            }
        });
    }

    @Override
    @Nonnull
    public Type<StationInputPayload> type() {
        return TYPE;
    }
}
