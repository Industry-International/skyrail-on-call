package com.xkmxz.skyrail_on_call.server.train.network;

import com.xkmxz.skyrail_on_call.network.NetworkProtocol;
import com.xkmxz.skyrail_on_call.network.NetworkRegistry;
import com.xkmxz.skyrail_on_call.server.menu.TrainSettingsMenu;
import com.xkmxz.skyrail_on_call.server.train.driving.DriverCruise;
import com.xkmxz.skyrail_on_call.server.train.journey.StationStops;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;

import javax.annotation.Nonnull;

public record StationInputPayload(int entityId, boolean settings) implements CustomPacketPayload {
    private static final Type<StationInputPayload> TYPE =
        NetworkProtocol.STATION_INPUT.type();
    private static final StreamCodec<RegistryFriendlyByteBuf, StationInputPayload> CODEC = StreamCodec.composite(
        ByteBufCodecs.VAR_INT, StationInputPayload::entityId,
        ByteBufCodecs.BOOL, StationInputPayload::settings,
        StationInputPayload::new);

    public static void register(NetworkRegistry registry) {
        registry.bind(TYPE, CODEC, (payload, context) -> {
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
