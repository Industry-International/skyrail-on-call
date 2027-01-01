package com.xkmxz.skyrail_on_call.server.train.network;

import com.xkmxz.skyrail_on_call.Skyrail_on_call;
import com.xkmxz.skyrail_on_call.server.train.runtime.NetworkTraffic;
import com.xkmxz.skyrail_on_call.server.train.runtime.NetworkTraffic.Channel;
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

public final class TrafficPayload {
    private static Consumer<State> receiver = state -> {};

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
            for (int i = 0; i < snapshot.packets().length; i++) {
                buf.writeVarLong(snapshot.packets()[i]);
                if (snapshot.packets()[i] == 0) continue;
                buf.writeVarLong(snapshot.bytes()[i]);
                buf.writeVarInt(snapshot.largest()[i]);
                buf.writeVarLong(snapshot.peaks()[i]);
            }
        }

        private static State read(FriendlyByteBuf buf, int channels) {
            long token = buf.readVarLong();
            boolean allowed = buf.readBoolean();
            if (!buf.readBoolean()) return new State(token, allowed, null);
            var data = new Snapshot(buf.readVarLong(), buf.readVarLong(), channels);
            for (int i = 0; i < data.up().length; i++) data.up()[i] = buf.readVarLong();
            for (int i = 0; i < data.down().length; i++) data.down()[i] = buf.readVarLong();
            for (int i = 0; i < data.packets().length; i++) {
                data.packets()[i] = buf.readVarLong();
                if (data.packets()[i] == 0) continue;
                data.bytes()[i] = buf.readVarLong();
                data.largest()[i] = buf.readVarInt();
                data.peaks()[i] = buf.readVarLong();
            }
            return new State(token, allowed, data);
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

    public static void setClientHandler(Consumer<State> handler) {
        receiver = handler;
    }

    public static void register(RegisterPayloadHandlersEvent event) {
        var registrar = event.registrar("1").optional();
        registrar.playToClient(State.TYPE, Channel.TRAFFIC_STATE.measure(State.CODEC),
            (packet, context) -> receiver.accept(packet));
        registrar.playToClient(BroadcastState.TYPE, Channel.TRAFFIC_STATE.measure(BroadcastState.CODEC),
            (packet, context) -> receiver.accept(packet.state));
        registrar.playToServer(Request.TYPE, Channel.TRAFFIC_REQUEST.measure(Request.CODEC), (request, context) -> {
            if (!(context.player() instanceof ServerPlayer player) || request.token() == 0
                || !player.connection.hasChannel(State.TYPE) || !TrainRuntime.timings().history().allowRequest(player)) return;
            boolean allowed = player.hasPermissions(2);
            boolean extended = player.connection.hasChannel(BroadcastState.TYPE);
            var state = new State(request.token(), allowed, allowed ? TrainRuntime.traffic().snapshot(extended) : null);
            if (extended) context.reply(new BroadcastState(state));
            else context.reply(state);
        });
    }

    private TrafficPayload() {}
}
