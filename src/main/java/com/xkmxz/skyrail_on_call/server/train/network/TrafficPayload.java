package com.xkmxz.skyrail_on_call.server.train.network;

import com.xkmxz.skyrail_on_call.Skyrail_on_call;
import com.xkmxz.skyrail_on_call.server.train.runtime.NetworkTraffic;
import com.xkmxz.skyrail_on_call.server.train.runtime.NetworkTraffic.Channel;
import com.xkmxz.skyrail_on_call.server.train.runtime.NetworkTraffic.Frame;
import com.xkmxz.skyrail_on_call.server.train.runtime.NetworkTraffic.Snapshot;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainRuntime;
import java.util.function.Consumer;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;

public final class TrafficPayload {
    private static Consumer<State> receiver = state -> {};
    private static Consumer<Update> updates = packet -> {};

    public record Poll(long token, long cursor) implements CustomPacketPayload {
        public static final Type<Poll> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(
            Skyrail_on_call.ID, "traffic_poll"));
        private static final StreamCodec<FriendlyByteBuf, Poll> CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_LONG, Poll::token, ByteBufCodecs.VAR_LONG, Poll::cursor, Poll::new);

        @Override
        public @Nonnull Type<Poll> type() { return TYPE; }
    }

    public record Request(long token) implements CustomPacketPayload {
        public static final Type<Request> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(
            Skyrail_on_call.ID, "traffic_request"));
        private static final StreamCodec<FriendlyByteBuf, Request> CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_LONG, Request::token, Request::new);

        @Override
        public @Nonnull Type<Request> type() {
            return TYPE;
        }
    }

    public record State(long token, boolean allowed, @Nullable Snapshot snapshot) implements CustomPacketPayload {
        public static final Type<State> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(
            Skyrail_on_call.ID, "traffic_state"));
        private static final StreamCodec<FriendlyByteBuf, State> CODEC = StreamCodec.ofMember(
            State::write, buf -> read(buf, NetworkTraffic.LEGACY_CHANNELS));

        // 固定窗口和通道顺序，空闲通道仅占一个字节。
        private void write(FriendlyByteBuf buf) {
            buf.writeVarLong(token);
            buf.writeBoolean(allowed);
            buf.writeBoolean(snapshot != null);
            if (snapshot == null) return;
            buf.writeVarLong(snapshot.broadcasts());
            buf.writeVarLong(snapshot.recipients());
            for (long value : snapshot.up()) buf.writeVarLong(value);
            for (long value : snapshot.down()) buf.writeVarLong(value);
            writeChannels(buf, snapshot, -1);
        }

        private static void writeChannels(FriendlyByteBuf buf, Snapshot data, int mask) {
            for (int i = 0; i < data.packets().length; i++) {
                if ((mask & (1 << i)) == 0) continue;
                buf.writeVarLong(data.packets()[i]);
                if (data.packets()[i] == 0) continue;
                buf.writeVarLong(data.bytes()[i]);
                buf.writeVarInt(data.largest()[i]);
                buf.writeVarLong(data.peaks()[i]);
            }
        }

        private static State read(FriendlyByteBuf buf, int channels) {
            long token = buf.readVarLong();
            boolean allowed = buf.readBoolean();
            if (!buf.readBoolean()) return new State(token, allowed, null);
            var data = new Snapshot(buf.readVarLong(), buf.readVarLong(), channels);
            for (int i = 0; i < data.up().length; i++) data.up()[i] = buf.readVarLong();
            for (int i = 0; i < data.down().length; i++) data.down()[i] = buf.readVarLong();
            readChannels(buf, data, -1);
            return new State(token, allowed, data);
        }

        private static void readChannels(FriendlyByteBuf buf, Snapshot data, int mask) {
            for (int i = 0; i < data.packets().length; i++) {
                if ((mask & (1 << i)) == 0) continue;
                data.packets()[i] = buf.readVarLong();
                if (data.packets()[i] == 0) continue;
                data.bytes()[i] = buf.readVarLong();
                data.largest()[i] = buf.readVarInt();
                data.peaks()[i] = buf.readVarLong();
            }
        }

        @Override
        public @Nonnull Type<State> type() {
            return TYPE;
        }
    }

    private record BroadcastState(State state) implements CustomPacketPayload {
        private static final Type<BroadcastState> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(
            Skyrail_on_call.ID, "traffic_broadcast_state"));
        private static final int CHANNELS = Channel.values().length;
        private static final StreamCodec<FriendlyByteBuf, BroadcastState> CODEC = StreamCodec.of(
            (buf, packet) -> packet.state.write(buf), buf -> new BroadcastState(State.read(buf, CHANNELS)));

        @Override
        public @Nonnull Type<BroadcastState> type() {
            return TYPE;
        }
    }

    public record Update(long token, long base, long cursor, int seconds, int mask, Snapshot data)
        implements CustomPacketPayload {
        public static final Type<Update> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(
            Skyrail_on_call.ID, "traffic_update"));
        private static final StreamCodec<FriendlyByteBuf, Update> CODEC = StreamCodec.ofMember(Update::write, Update::read);

        private static Update between(long token, @Nullable Frame previous, Frame current) {
            Snapshot data = current.snapshot();
            if (previous == null || current.second() < previous.second()
                || current.second() - previous.second() >= NetworkTraffic.WINDOW) {
                return new Update(token, 0, current.cursor(), NetworkTraffic.WINDOW, -1, data);
            }
            int elapsed = (int) (current.second() - previous.second());
            Snapshot old = previous.snapshot();
            int mask = 0;
            for (int i = 0; i < data.packets().length; i++) {
                if (old.packets()[i] != data.packets()[i] || old.bytes()[i] != data.bytes()[i]
                    || old.largest()[i] != data.largest()[i] || old.peaks()[i] != data.peaks()[i]) {
                    mask |= 1 << i;
                }
            }
            return new Update(token, previous.cursor(), current.cursor(), elapsed, mask, data);
        }

        private void write(FriendlyByteBuf buf) {
            buf.writeVarLong(token);
            buf.writeVarLong(base);
            buf.writeVarLong(cursor);
            if (base != 0) {
                buf.writeByte(seconds);
                buf.writeVarInt(mask);
            }
            buf.writeVarLong(data.broadcasts());
            buf.writeVarLong(data.recipients());
            for (int i = NetworkTraffic.WINDOW - seconds; i < NetworkTraffic.WINDOW; i++) {
                buf.writeVarLong(data.up()[i]);
                buf.writeVarLong(data.down()[i]);
            }
            State.writeChannels(buf, data, mask);
        }

        private static Update read(FriendlyByteBuf buf) {
            long token = buf.readVarLong();
            long base = buf.readVarLong();
            long cursor = buf.readVarLong();
            int seconds = base == 0 ? NetworkTraffic.WINDOW : buf.readUnsignedByte();
            int mask = base == 0 ? -1 : buf.readVarInt();
            if (seconds > NetworkTraffic.WINDOW) throw new IllegalArgumentException("Invalid traffic window");
            var data = new Snapshot(buf.readVarLong(), buf.readVarLong(), BroadcastState.CHANNELS);
            for (int i = NetworkTraffic.WINDOW - seconds; i < NetworkTraffic.WINDOW; i++) {
                data.up()[i] = buf.readVarLong();
                data.down()[i] = buf.readVarLong();
            }
            State.readChannels(buf, data, mask);
            return new Update(token, base, cursor, seconds, mask, data);
        }

        // 本地直连可能直接收到服务端共享的完整快照，合并时始终写入独立数组。
        public Snapshot merge(Snapshot previous) {
            if (base == 0) return data;
            var result = new Snapshot(data.broadcasts(), data.recipients(), data.packets().length);
            int kept = NetworkTraffic.WINDOW - seconds;
            System.arraycopy(previous.up(), seconds, result.up(), 0, kept);
            System.arraycopy(previous.down(), seconds, result.down(), 0, kept);
            System.arraycopy(data.up(), kept, result.up(), kept, seconds);
            System.arraycopy(data.down(), kept, result.down(), kept, seconds);
            for (int i = 0; i < data.packets().length; i++) {
                Snapshot source = (mask & (1 << i)) == 0 ? previous : data;
                result.packets()[i] = source.packets()[i];
                result.bytes()[i] = source.bytes()[i];
                result.largest()[i] = source.largest()[i];
                result.peaks()[i] = source.peaks()[i];
            }
            return result;
        }

        @Override
        public @Nonnull Type<Update> type() { return TYPE; }
    }

    public static void setClientHandler(Consumer<State> handler, Consumer<Update> updateHandler) {
        receiver = handler;
        updates = updateHandler;
    }

    public static void register(RegisterPayloadHandlersEvent event) {
        var registrar = event.registrar("1").optional();
        registrar.playToClient(State.TYPE, Channel.TRAFFIC_STATE.measure(State.CODEC),
            (packet, context) -> receiver.accept(packet));
        registrar.playToClient(BroadcastState.TYPE, Channel.TRAFFIC_STATE.measure(BroadcastState.CODEC),
            (packet, context) -> receiver.accept(packet.state));
        registrar.playToClient(Update.TYPE, Channel.TRAFFIC_STATE.measure(Update.CODEC),
            (packet, context) -> updates.accept(packet));
        registrar.playToServer(Poll.TYPE, Channel.TRAFFIC_REQUEST.measure(Poll.CODEC),
            (poll, context) -> reply(poll.token(), poll.cursor(), context));
        registrar.playToServer(Request.TYPE, Channel.TRAFFIC_REQUEST.measure(Request.CODEC),
            (request, context) -> reply(request.token(), null, context));
    }

    private static void reply(long token, @Nullable Long cursor, IPayloadContext context) {
        if (!(context.player() instanceof ServerPlayer player) || token == 0
            || !player.connection.hasChannel(State.TYPE) || TrainRuntime.timings().history().shouldThrottle(player)) return;
        boolean allowed = player.hasPermissions(2);
        var traffic = TrainRuntime.traffic();
        if (allowed && cursor != null && player.connection.hasChannel(Update.TYPE)) {
            Frame current = traffic.latest();
            if (current != null) {
                context.reply(Update.between(token, traffic.frame(cursor), current));
                return;
            }
        }
        boolean extended = player.connection.hasChannel(BroadcastState.TYPE);
        var state = new State(token, allowed, allowed ? traffic.snapshot(extended) : null);
        if (extended) context.reply(new BroadcastState(state));
        else context.reply(state);
    }

    private TrafficPayload() {}
}
