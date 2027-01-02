package com.xkmxz.skyrail_on_call.server.train.network;

import com.xkmxz.skyrail_on_call.network.NetworkProtocol;
import com.xkmxz.skyrail_on_call.network.NetworkRegistry;
import com.xkmxz.skyrail_on_call.server.network.NetworkGateway;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainRuntime;
import com.xkmxz.skyrail_on_call.train.monitor.MemoryHistory;
import com.xkmxz.skyrail_on_call.train.monitor.MemoryHistory.Sample;
import io.netty.handler.codec.DecoderException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import javax.annotation.Nonnull;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;

public final class MemoryPayload {
    private MemoryPayload() {}

    private static Consumer<State> receiver = state -> {};

    public static void setClientHandler(Consumer<State> handler) {
        receiver = handler;
    }

    public record Request(long token, long after) implements CustomPacketPayload {
        public static final Type<Request> TYPE = NetworkProtocol.MEMORY_REQUEST.type();
        private static final StreamCodec<FriendlyByteBuf, Request> CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_LONG, Request::token, ByteBufCodecs.VAR_LONG, Request::after, Request::new);

        @Override public @Nonnull Type<Request> type() { return TYPE; }
    }

    public record State(long token, boolean allowed, long base, List<Sample> samples) implements CustomPacketPayload {
        public static final Type<State> TYPE = NetworkProtocol.MEMORY_STATE.type();
        private static final StreamCodec<FriendlyByteBuf, State> CODEC = StreamCodec.ofMember(State::write, State::read);

        @Override public @Nonnull Type<State> type() { return TYPE; }

        private void write(FriendlyByteBuf buf) {
            buf.writeVarLong(token);
            buf.writeBoolean(allowed);
            buf.writeVarLong(base);
            buf.writeVarInt(samples.size());
            for (var sample : samples) {
                buf.writeVarLong(sample.time());
                buf.writeVarLong(sample.used());
                buf.writeVarLong(sample.committed());
                buf.writeVarLong(sample.max());
                buf.writeVarInt(sample.trains());
                buf.writeVarInt(sample.previews());
                buf.writeVarInt(sample.history());
            }
        }

        private static State read(FriendlyByteBuf buf) {
            long token = buf.readVarLong();
            boolean allowed = buf.readBoolean();
            long base = buf.readVarLong();
            int count = buf.readVarInt();
            if (count < 0 || count > MemoryHistory.CAPACITY) throw new DecoderException("Invalid memory sample count");
            var samples = new ArrayList<Sample>(count);
            for (int i = 0; i < count; i++) {
                samples.add(new Sample(buf.readVarLong(), buf.readVarLong(), buf.readVarLong(), buf.readVarLong(),
                    buf.readVarInt(), buf.readVarInt(), buf.readVarInt()));
            }
            return new State(token, allowed, base, List.copyOf(samples));
        }
    }

    public static void register(NetworkRegistry registry) {
        registry.bind(State.TYPE, State.CODEC, (packet, context) -> receiver.accept(packet));
        registry.bind(Request.TYPE, Request.CODEC, (packet, context) -> {
            if (!(context.player() instanceof ServerPlayer player) || packet.token() == 0
                || !player.connection.hasChannel(State.TYPE) || TrainRuntime.session(player).throttleMonitor()) return;
            boolean allowed = player.hasPermissions(2)
                || !player.server.isDedicatedServer() && player.server.isSingleplayerOwner(player.getGameProfile());
            var memory = TrainRuntime.memory();
            long base = allowed ? memory.base(packet.after()) : 0;
            NetworkGateway.reply(context, new State(packet.token(), allowed, base,
                allowed ? memory.after(base) : List.of()));
        });
    }
}
