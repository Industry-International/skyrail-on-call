package com.xkmxz.skyrail_on_call.server.menu;

import com.xkmxz.skyrail_on_call.network.NetworkProtocol;
import com.xkmxz.skyrail_on_call.network.NetworkRegistry;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;

import javax.annotation.Nonnull;

public record ClaimSearchPayload(int menuId, String query) implements CustomPacketPayload {
    public static final int MAX_LENGTH = 128;
    public static final Type<ClaimSearchPayload> TYPE =
        NetworkProtocol.CLAIM_SEARCH.type();
    private static final StreamCodec<RegistryFriendlyByteBuf, ClaimSearchPayload> CODEC = StreamCodec.composite(
        ByteBufCodecs.VAR_INT, ClaimSearchPayload::menuId,
        ByteBufCodecs.stringUtf8(MAX_LENGTH), ClaimSearchPayload::query,
        ClaimSearchPayload::new);

    public static void register(NetworkRegistry registry) {
        registry.bind(TYPE, CODEC, (payload, context) -> {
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
