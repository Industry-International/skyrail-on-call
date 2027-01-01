package com.xkmxz.skyrail_on_call.server.train.network;

import com.mojang.logging.LogUtils;
import com.xkmxz.skyrail_on_call.Skyrail_on_call;
import com.xkmxz.skyrail_on_call.server.train.runtime.NetworkTraffic.Channel;
import com.xkmxz.skyrail_on_call.server.train.generation.GenerationSettings;
import java.nio.charset.StandardCharsets;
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
import net.neoforged.neoforge.network.handling.IPayloadContext;

public final class GenerationPayload {
    public enum Result { OPEN, READY, SAVED, DENIED, CONFLICT, FAILED, TOO_LARGE }
    public enum Kind { PACK, GROUP, MISSING }
    public record Entry(Kind kind, String id, String name, int weight, String carriages, String dependencies) {
        public Entry withWeight(int value) {
            return new Entry(kind, id, name, value, carriages, dependencies);
        }
    }

    public record Change(int index, int weight) {}

    // 目录指纹不含权重。行号、语言、编组或依赖变化时必须重新接收目录。
    public static UUID layout(List<Entry> entries) {
        var key = new StringBuilder();
        for (Entry entry : entries) {
            key.append(entry.kind()).append(':').append(entry.id().length()).append(':').append(entry.id())
                .append(':').append(entry.name().length()).append(':').append(entry.name())
                .append(':').append(entry.carriages()).append(':').append(entry.dependencies().length())
                .append(':').append(entry.dependencies());
        }
        return UUID.nameUUIDFromBytes(key.toString().getBytes(StandardCharsets.UTF_8));
    }

    public sealed interface Submission extends CustomPacketPayload permits Request, Patch, Conditional {
        long token();
        UUID revision();
    }

    // 原协议每行 4 B，增量协议用行号差和有符号 24 位权重，满目录也低于 32 KiB。
    public static final int MAX_ROWS = 8000;
    private static final UUID EMPTY = new UUID(0, 0);
    private static Consumer<State> receiver = state -> {};
    private static Consumer<Patch> savedReceiver = patch -> {};
    private static Consumer<Weights> weightsReceiver = packet -> {};

    public record Request(long token, UUID revision, int[] weights) implements Submission {
        private static final Type<Request> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(
            Skyrail_on_call.ID, "generation_request"));
        private static final StreamCodec<FriendlyByteBuf, Request> CODEC = StreamCodec.ofMember(Request::write, Request::read);

        public static Request load(long token) {
            return new Request(token, EMPTY, new int[0]);
        }

        public boolean loading() {
            return revision.equals(EMPTY);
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

    public record Patch(long token, UUID revision, List<Change> changes) implements Submission {
        public static final Type<Patch> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(
            Skyrail_on_call.ID, "generation_patch"));
        private static final StreamCodec<FriendlyByteBuf, Patch> CODEC = StreamCodec.ofMember(Patch::write, Patch::read);

        private void write(FriendlyByteBuf buf) {
            buf.writeLong(token);
            buf.writeUUID(revision);
            buf.writeVarInt(changes.size());
            int previous = -1;
            for (var change : changes) {
                buf.writeVarInt(change.index() - previous);
                buf.writeMedium(change.weight());
                previous = change.index();
            }
        }

        private static Patch read(FriendlyByteBuf buf) {
            long token = buf.readLong();
            UUID revision = buf.readUUID();
            int count = rowCount(buf);
            var changes = new ArrayList<Change>(count);
            int index = -1;
            for (int i = 0; i < count; i++) {
                int step = buf.readVarInt();
                if (step <= 0 || step > MAX_ROWS) throw new IllegalArgumentException("Invalid generation row step");
                index += step;
                changes.add(new Change(index, buf.readMedium()));
            }
            return new Patch(token, revision, changes);
        }

        @Override
        public @Nonnull Type<Patch> type() {
            return TYPE;
        }
    }

    public record Conditional(UUID layout, boolean saving, Patch patch) implements Submission {
        public static final Type<Conditional> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(
            Skyrail_on_call.ID, "generation_conditional"));
        private static final StreamCodec<FriendlyByteBuf, Conditional> CODEC = StreamCodec.of(
            (buf, value) -> {
                buf.writeUUID(value.layout);
                buf.writeBoolean(value.saving);
                value.patch.write(buf);
            }, buf -> new Conditional(buf.readUUID(), buf.readBoolean(), Patch.read(buf)));

        @Override public long token() { return patch.token(); }
        @Override public UUID revision() { return patch.revision(); }
        @Override public @Nonnull Type<Conditional> type() { return TYPE; }
    }

    public record Weights(long token, boolean conflict, UUID revision, int[] values) implements CustomPacketPayload {
        public static final Type<Weights> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(
            Skyrail_on_call.ID, "generation_weights"));
        private static final StreamCodec<FriendlyByteBuf, Weights> CODEC = StreamCodec.of(
            (buf, packet) -> {
                buf.writeLong(packet.token);
                buf.writeBoolean(packet.conflict);
                buf.writeUUID(packet.revision);
                buf.writeVarInt(packet.values.length);
                for (int weight : packet.values) buf.writeMedium(weight);
            }, buf -> {
                long token = buf.readLong();
                boolean conflict = buf.readBoolean();
                UUID revision = buf.readUUID();
                int[] values = new int[rowCount(buf)];
                for (int i = 0; i < values.length; i++) values[i] = buf.readMedium();
                return new Weights(token, conflict, revision, values);
            });

        @Override public @Nonnull Type<Weights> type() { return TYPE; }
    }

    public record Saved(Patch patch) implements CustomPacketPayload {
        public static final Type<Saved> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(
            Skyrail_on_call.ID, "generation_saved"));
        private static final StreamCodec<FriendlyByteBuf, Saved> CODEC = StreamCodec.of(
            (buf, saved) -> Patch.CODEC.encode(buf, saved.patch), buf -> new Saved(Patch.CODEC.decode(buf)));

        @Override
        public @Nonnull Type<Saved> type() {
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

        public boolean refreshedAfterConflict() {
            return result == Result.CONFLICT && !revision.equals(EMPTY);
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

    public static void setClientHandler(Consumer<State> handler, Consumer<Patch> savedHandler,
                                        Consumer<Weights> weightsHandler) {
        weightsReceiver = weightsHandler;
        receiver = handler;
        savedReceiver = savedHandler;
    }

    public static int open(ServerPlayer player) {
        PacketDistributor.sendToPlayer(player, new State(0, Result.OPEN));
        return 1;
    }

    public static void register(RegisterPayloadHandlersEvent event) {
        var registrar = event.registrar("1");
        registrar.playToClient(State.TYPE, Channel.GENERATION_STATE.measure(State.CODEC), (state, context) -> receiver.accept(state));
        registrar.playToServer(Request.TYPE, Channel.GENERATION_REQUEST.measure(Request.CODEC), GenerationPayload::handle);
        var optional = registrar.optional();
        optional.playToServer(Conditional.TYPE, Channel.GENERATION_REQUEST.measure(Conditional.CODEC), GenerationPayload::handle);
        optional.playToClient(Weights.TYPE, Channel.GENERATION_STATE.measure(Weights.CODEC),
            (packet, context) -> weightsReceiver.accept(packet));
        optional.playToServer(Patch.TYPE, Channel.GENERATION_REQUEST.measure(Patch.CODEC), GenerationPayload::handle);
        optional.playToClient(Saved.TYPE, Channel.GENERATION_STATE.measure(Saved.CODEC),
            (saved, context) -> savedReceiver.accept(saved.patch));
    }

    private static void handle(Submission request, IPayloadContext context) {
        if (!(context.player() instanceof ServerPlayer player) || request.token() == 0) return;
        if (!player.hasPermissions(2)) {
            context.reply(new State(request.token(), Result.DENIED));
            return;
        }
        if ((request instanceof Patch && !player.connection.hasChannel(Saved.TYPE))
            || (request instanceof Conditional query && (!player.connection.hasChannel(Weights.TYPE)
                || query.saving() && !player.connection.hasChannel(Saved.TYPE)))) {
            context.reply(new State(request.token(), Result.FAILED));
            return;
        }
        CustomPacketPayload response;
        try {
            response = GenerationSettings.handle(request, player.clientInformation().language());
        } catch (RuntimeException failure) {
            LogUtils.getLogger().warn("Could not process train generation settings for {}", player.getUUID(), failure);
            response = new State(request.token(), Result.FAILED);
        }
        context.reply(response);
    }

    private GenerationPayload() {}
}
