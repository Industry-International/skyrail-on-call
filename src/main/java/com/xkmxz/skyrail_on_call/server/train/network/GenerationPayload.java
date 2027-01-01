package com.xkmxz.skyrail_on_call.server.train.network;

import com.mojang.logging.LogUtils;
import com.xkmxz.skyrail_on_call.Skyrail_on_call;
import com.xkmxz.skyrail_on_call.server.train.runtime.NetworkTraffic.Channel;
import com.xkmxz.skyrail_on_call.server.train.generation.GenerationSettings;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import javax.annotation.Nonnull;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

public final class GenerationPayload {
    public enum Result { OPEN, READY, SAVED, DENIED, CONFLICT, FAILED, TOO_LARGE }
    public enum Kind { PACK, GROUP, MISSING }
    public record Entry(Kind kind, String id, String name, int weight, String carriages, String dependencies) {}

    // 一行一个 int，确保提交包小于 32 KiB。
    public static final int MAX_ROWS = 8000;
    private static final UUID EMPTY = new UUID(0, 0);
    private static Consumer<State> receiver = state -> {};

    public record Request(long token, UUID revision, int[] weights) implements CustomPacketPayload {
        private static final Type<Request> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(
            Skyrail_on_call.ID, "generation_request"));
        private static final StreamCodec<FriendlyByteBuf, Request> CODEC = StreamCodec.ofMember(Request::write, Request::read);

        public static Request load(long token) {
            return new Request(token, EMPTY, new int[0]);
        }

        public boolean saving() {
            return !revision.equals(EMPTY);
        }

        private void write(FriendlyByteBuf buf) {
            buf.writeLong(token);
            buf.writeUUID(revision);
            buf.writeVarInt(weights.length);
            for (int weight : weights) buf.writeInt(weight);
        }

        private static Request read(FriendlyByteBuf buf) {
            long token = buf.readLong();
            UUID revision = buf.readUUID();
            int[] weights = new int[rowCount(buf)];
            for (int i = 0; i < weights.length; i++) weights[i] = buf.readInt();
            return new Request(token, revision, weights);
        }

        @Override
        public @Nonnull Type<Request> type() {
            return TYPE;
        }
    }

    public record State(long token, Result result, UUID revision, List<Entry> entries) implements CustomPacketPayload {
        private static final Type<State> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(
            Skyrail_on_call.ID, "generation_state"));
        private static final StreamCodec<FriendlyByteBuf, State> CODEC = StreamCodec.ofMember(State::write, State::read);

        public State(long token, Result result) {
            this(token, result, EMPTY, List.of());
        }

        private void write(FriendlyByteBuf buf) {
            buf.writeLong(token);
            buf.writeEnum(result);
            buf.writeUUID(revision);
            buf.writeVarInt(entries.size());
            for (var entry : entries) {
                buf.writeEnum(entry.kind());
                buf.writeUtf(entry.id());
                buf.writeUtf(entry.name());
                buf.writeInt(entry.weight());
                buf.writeUtf(entry.carriages());
                buf.writeUtf(entry.dependencies());
            }
        }

        private static State read(FriendlyByteBuf buf) {
            long token = buf.readLong();
            Result result = buf.readEnum(Result.class);
            UUID revision = buf.readUUID();
            int count = rowCount(buf);
            var entries = new ArrayList<Entry>(count);
            for (int i = 0; i < count; i++) {
                entries.add(new Entry(buf.readEnum(Kind.class), buf.readUtf(), buf.readUtf(),
                    buf.readInt(), buf.readUtf(), buf.readUtf()));
            }
            return new State(token, result, revision, entries);
        }

        @Override
        public @Nonnull Type<State> type() {
            return TYPE;
        }
    }

    private static int rowCount(FriendlyByteBuf buf) {
        int count = buf.readVarInt();
        if (count < 0 || count > MAX_ROWS) throw new IllegalArgumentException("Invalid generation row count");
        return count;
    }

    public static void setClientHandler(Consumer<State> handler) {
        receiver = handler;
    }

    public static int open(ServerPlayer player) {
        PacketDistributor.sendToPlayer(player, new State(0, Result.OPEN));
        return 1;
    }

    public static void register(RegisterPayloadHandlersEvent event) {
        var registrar = event.registrar("1");
        registrar.playToClient(State.TYPE, Channel.GENERATION_STATE.measure(State.CODEC), (state, context) -> receiver.accept(state));
        registrar.playToServer(Request.TYPE, Channel.GENERATION_REQUEST.measure(Request.CODEC), (request, context) -> {
            if (!(context.player() instanceof ServerPlayer player) || request.token() == 0) return;
            if (!player.hasPermissions(2)) {
                context.reply(new State(request.token(), Result.DENIED));
                return;
            }
            State response;
            try {
                response = GenerationSettings.handle(request, player.clientInformation().language());
            } catch (RuntimeException failure) {
                LogUtils.getLogger().warn("Could not process train generation settings for {}", player.getUUID(), failure);
                response = new State(request.token(), Result.FAILED);
            }
            context.reply(response);
        });
    }

    private GenerationPayload() {}
}
