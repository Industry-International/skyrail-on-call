package com.xkmxz.skyrail_on_call.server.menu;

import com.xkmxz.skyrail_on_call.Skyrail_on_call;
import com.xkmxz.skyrail_on_call.server.train.runtime.NetworkTraffic.Channel;
import java.util.Objects;
import javax.annotation.Nonnull;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.PacketDistributor;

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

        @Override @Nonnull public Type<Request> type() { return TYPE; }
    }

    public record State(int menu, CompoundTag data) implements CustomPacketPayload {
        private static final Type<State> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Skyrail_on_call.ID, "nav_state"));
        private static final StreamCodec<RegistryFriendlyByteBuf, State> CODEC = StreamCodec.of(
            (buffer, value) -> {
                buffer.writeVarInt(value.menu);
                buffer.writeNbt(value.data);
            },
            buffer -> new State(buffer.readVarInt(), Objects.requireNonNull(buffer.readNbt())));

        @Override @Nonnull public Type<State> type() { return TYPE; }
    }

    record Delta(int menu, CompoundTag changes, ListTag removed) implements CustomPacketPayload {
        private static final Type<Delta> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Skyrail_on_call.ID, "nav_delta"));
        private static final StreamCodec<RegistryFriendlyByteBuf, Delta> CODEC = StreamCodec.of(
            (buffer, value) -> {
                buffer.writeVarInt(value.menu);
                buffer.writeNbt(value.changes);
                buffer.writeNbt(value.removed);
            },
            buffer -> new Delta(buffer.readVarInt(), Objects.requireNonNull(buffer.readNbt()),
                (ListTag) Objects.requireNonNull(buffer.readNbt(NbtAccounter.create(65536)))));

        @Override @Nonnull public Type<Delta> type() { return TYPE; }

        static Delta between(int menu, CompoundTag previous, CompoundTag next) {
            var changes = new CompoundTag();
            var removed = new ListTag();
            for (var key : next.getAllKeys()) {
                var value = Objects.requireNonNull(next.get(key));
                if (!Objects.equals(value, previous.get(key))) changes.put(key, value);
            }
            for (var key : previous.getAllKeys()) {
                if (!next.contains(key)) removed.add(StringTag.valueOf(key));
            }
            return new Delta(menu, changes, removed);
        }

        CompoundTag apply(CompoundTag previous) {
            var next = new CompoundTag();
            for (var key : previous.getAllKeys()) next.put(key, Objects.requireNonNull(previous.get(key)));
            for (var key : removed) next.remove(key.getAsString());
            for (var key : changes.getAllKeys()) next.put(key, Objects.requireNonNull(changes.get(key)));
            return next;
        }
    }

    static void send(ServerPlayer player, int menu, CompoundTag previous, CompoundTag next) {
        if (previous.isEmpty() || !player.connection.hasChannel(Delta.TYPE)) {
            PacketDistributor.sendToPlayer(player, new State(menu, next));
        } else {
            PacketDistributor.sendToPlayer(player, Delta.between(menu, previous, next));
        }
    }

    public static void register(RegisterPayloadHandlersEvent event) {
        var registrar = event.registrar("1");
        registrar.playToServer(Request.TYPE, Channel.NAV_REQUEST.measure(Request.CODEC), (packet, context) -> {
            if (context.player() instanceof ServerPlayer player && player.containerMenu instanceof NavigationMenu menu
                && menu.containerId == packet.menu) menu.act(player, packet);
        });
        registrar.playToClient(State.TYPE, Channel.NAV_STATE.measure(State.CODEC), (packet, context) -> {
            if (context.player().containerMenu instanceof NavigationMenu menu && menu.containerId == packet.menu) {
                menu.receive(packet.data);
            }
        });
        registrar.optional().playToClient(Delta.TYPE, Channel.NAV_DELTA.measure(Delta.CODEC), (packet, context) -> {
            if (context.player().containerMenu instanceof NavigationMenu menu && menu.containerId == packet.menu) {
                menu.receive(packet.apply(menu.snapshot()));
            }
        });
    }

    private NavigationPayload() {}
}
