package com.xkmxz.skyrail_on_call.server.menu;

import com.xkmxz.skyrail_on_call.Skyrail_on_call;
import java.util.Objects;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

public final class NavigationPayload {
    public record Request(int menu, NavigationMenu.Action action, CompoundTag data) implements CustomPacketPayload {
        private static final Type<Request> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Skyrail_on_call.ID, "nav_request"));
        private static final StreamCodec<RegistryFriendlyByteBuf, Request> CODEC = StreamCodec.of(
            (buffer, value) -> {
                buffer.writeVarInt(value.menu);
                buffer.writeEnum(value.action);
                buffer.writeNbt(value.data);
            },
            buffer -> new Request(buffer.readVarInt(), buffer.readEnum(NavigationMenu.Action.class),
                Objects.requireNonNull(buffer.readNbt())));

        @Override public Type<Request> type() { return TYPE; }
    }

    public record State(int menu, CompoundTag data) implements CustomPacketPayload {
        private static final Type<State> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Skyrail_on_call.ID, "nav_state"));
        private static final StreamCodec<RegistryFriendlyByteBuf, State> CODEC = StreamCodec.of(
            (buffer, value) -> {
                buffer.writeVarInt(value.menu);
                buffer.writeNbt(value.data);
            },
            buffer -> new State(buffer.readVarInt(), Objects.requireNonNull(buffer.readNbt())));

        @Override public Type<State> type() { return TYPE; }
    }

    public static void register(RegisterPayloadHandlersEvent event) {
        var registrar = event.registrar("1");
        registrar.playToServer(Request.TYPE, Request.CODEC, (packet, context) -> {
            if (context.player() instanceof ServerPlayer player && player.containerMenu instanceof NavigationMenu menu
                && menu.containerId == packet.menu) menu.act(player, packet);
        });
        registrar.playToClient(State.TYPE, State.CODEC, (packet, context) -> {
            if (context.player().containerMenu instanceof NavigationMenu menu && menu.containerId == packet.menu) {
                menu.receive(packet.data);
            }
        });
    }

    private NavigationPayload() {}
}
