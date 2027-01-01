package com.xkmxz.skyrail_on_call.server.menu;

import com.xkmxz.skyrail_on_call.Skyrail_on_call;
import com.xkmxz.skyrail_on_call.server.train.runtime.NetworkTraffic.Channel;
import java.util.Objects;
import java.util.UUID;
import javax.annotation.Nonnull;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

public final class TrainEditorPayload {
    public record Action(int menu, int kind, boolean editing, UUID session, UUID train,
                         int selectionCarriage, int selectionCount, long first, long second)
        implements CustomPacketPayload {
        private static final Type<Action> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(Skyrail_on_call.ID, "train_editor_action"));
        private static final StreamCodec<RegistryFriendlyByteBuf, Action> CODEC = StreamCodec.of(
            (buffer, action) -> {
                buffer.writeVarInt(action.menu);
                buffer.writeVarInt(action.kind);
                buffer.writeBoolean(action.editing);
                buffer.writeNullable(action.session, (b, id) -> b.writeUUID(id));
                buffer.writeNullable(action.train, (b, id) -> b.writeUUID(id));
                buffer.writeVarInt(action.selectionCarriage);
                buffer.writeVarInt(action.selectionCount);
                buffer.writeLong(action.first);
                buffer.writeLong(action.second);
            },
            buffer -> new Action(buffer.readVarInt(), buffer.readVarInt(), buffer.readBoolean(),
                buffer.readNullable(b -> b.readUUID()), buffer.readNullable(b -> b.readUUID()),
                buffer.readVarInt(), buffer.readVarInt(), buffer.readLong(), buffer.readLong()));

        @Override
        @Nonnull
        public Type<Action> type() {
            return TYPE;
        }
    }

    public record State(int menu, boolean reply, CompoundTag data) implements CustomPacketPayload {
        private static final Type<State> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(Skyrail_on_call.ID, "train_editor_state"));
        private static final StreamCodec<RegistryFriendlyByteBuf, State> CODEC = StreamCodec.of(
            (buffer, state) -> {
                buffer.writeVarInt(state.menu);
                buffer.writeBoolean(state.reply);
                buffer.writeNbt(state.data);
            },
            buffer -> new State(buffer.readVarInt(), buffer.readBoolean(), Objects.requireNonNull(buffer.readNbt())));

        @Override
        @Nonnull
        public Type<State> type() {
            return TYPE;
        }
    }

    public record Ack(int menu, int sequence) implements CustomPacketPayload {
        static final Type<Ack> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(Skyrail_on_call.ID, "train_editor_ack"));
        private static final StreamCodec<RegistryFriendlyByteBuf, Ack> CODEC = StreamCodec.of(
            (buffer, ack) -> {
                buffer.writeVarInt(ack.menu);
                buffer.writeVarInt(ack.sequence);
            },
            buffer -> new Ack(buffer.readVarInt(), buffer.readVarInt()));

        @Override
        public @Nonnull Type<Ack> type() {
            return TYPE;
        }
    }

    public static void register(RegisterPayloadHandlersEvent event) {
        var registrar = event.registrar("1");
        registrar.playToServer(Action.TYPE, Channel.EDIT_ACTION.measure(Action.CODEC), (packet, context) -> {
            if (context.player() instanceof ServerPlayer player
                && player.containerMenu instanceof TrainEditorMenu menu && menu.containerId == packet.menu) {
                menu.act(player, packet);
            }
        });
        registrar.optional().playToClient(Ack.TYPE, Channel.EDIT_REPLY.measure(Ack.CODEC), (packet, context) -> {
            if (context.player().containerMenu instanceof TrainEditorMenu menu && menu.containerId == packet.menu) {
                menu.acknowledge(packet.sequence);
            }
        });
        registrar.playToClient(State.TYPE, Channel.EDIT_STATE.measure(State.CODEC,
            state -> state.reply() ? Channel.EDIT_REPLY : Channel.EDIT_STATE), (packet, context) -> {
            if (context.player().containerMenu instanceof TrainEditorMenu menu && menu.containerId == packet.menu) {
                menu.receive(packet.data, packet.reply);
            }
        });
    }

    private TrainEditorPayload() {}
}

