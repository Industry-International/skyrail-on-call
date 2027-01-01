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

public record ClaimSearchPayload(int menuId, String query) implements CustomPacketPayload {
    public static final int MAX_LENGTH = 128;
    public static final Type<ClaimSearchPayload> TYPE =
        new Type<>(ResourceLocation.fromNamespaceAndPath(Skyrail_on_call.ID, "claim_search"));
    private static final StreamCodec<RegistryFriendlyByteBuf, ClaimSearchPayload> CODEC = StreamCodec.composite(
        ByteBufCodecs.VAR_INT, ClaimSearchPayload::menuId,
        ByteBufCodecs.stringUtf8(MAX_LENGTH), ClaimSearchPayload::query,
        ClaimSearchPayload::new);

    public static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("1").playToServer(TYPE, Channel.CLAIM_SEARCH.measure(CODEC), (payload, context) -> {
            if (context.player() instanceof ServerPlayer player
                && player.containerMenu instanceof ClaimMenu menu && menu.containerId == payload.menuId()) {
                menu.search(player, payload.query());
            }
        });
    }

    @Override
    @Nonnull
    public Type<ClaimSearchPayload> type() {
        return TYPE;
    }
}
