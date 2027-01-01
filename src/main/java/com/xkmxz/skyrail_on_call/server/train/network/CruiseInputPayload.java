package com.xkmxz.skyrail_on_call.server.train.network;

import com.xkmxz.skyrail_on_call.Skyrail_on_call;
import com.xkmxz.skyrail_on_call.server.train.runtime.NetworkTraffic.Channel;
import com.xkmxz.skyrail_on_call.server.train.driving.DriverCruise;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

import javax.annotation.Nonnull;

public record CruiseInputPayload(int entityId, int gearChange) implements CustomPacketPayload {
    public static final Type<CruiseInputPayload> TYPE =
        new Type<>(ResourceLocation.fromNamespaceAndPath(Skyrail_on_call.ID, "cruise_input"));
    private static final StreamCodec<RegistryFriendlyByteBuf, CruiseInputPayload> CODEC = StreamCodec.composite(
        ByteBufCodecs.VAR_INT, CruiseInputPayload::entityId,
        ByteBufCodecs.VAR_INT, CruiseInputPayload::gearChange,
        CruiseInputPayload::new);

    public static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("1").playToServer(TYPE, Channel.CRUISE.measure(CODEC), (payload, context) -> {
            if (context.player() instanceof ServerPlayer player) {
                DriverCruise.input(player, payload.entityId(), payload.gearChange());
            }
        });
    }

    @Override
    @Nonnull
    public Type<CruiseInputPayload> type() {
        return TYPE;
    }
}
