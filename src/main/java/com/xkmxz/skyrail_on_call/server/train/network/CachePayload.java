package com.xkmxz.skyrail_on_call.server.train.network;

import com.xkmxz.skyrail_on_call.network.NetworkProtocol;
import com.xkmxz.skyrail_on_call.network.NetworkRegistry;
import com.xkmxz.skyrail_on_call.server.network.NetworkGateway;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainRuntime;
import com.xkmxz.skyrail_on_call.server.train.cache.MemoryCache.Stats;
import io.netty.handler.codec.DecoderException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;
import javax.annotation.Nonnull;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;

public final class CachePayload {
    private CachePayload() {}

    private static Consumer<State> receiver = state -> {};

    public static void setClientHandler(Consumer<State> handler) {
        receiver = handler;
    }

    public record Request(long token) implements CustomPacketPayload {
        public static final Type<Request> TYPE = NetworkProtocol.CACHE_REQUEST.type();
        private static final StreamCodec<FriendlyByteBuf, Request> CODEC = ByteBufCodecs.VAR_LONG.map(Request::new, Request::token).cast();

        @Override public @Nonnull Type<Request> type() { return TYPE; }
    }

    public record State(long token, boolean allowed, Map<String, Stats> modules,
                        Map<String, Long> metrics) implements CustomPacketPayload {
        public static final Type<State> TYPE = NetworkProtocol.CACHE_STATE.type();
        private static final StreamCodec<FriendlyByteBuf, State> CODEC = StreamCodec.ofMember(State::write, State::read);

        public State {
            modules = Map.copyOf(modules);
            metrics = Map.copyOf(metrics);
        }

        @Override public @Nonnull Type<State> type() { return TYPE; }

        private void write(FriendlyByteBuf buf) {
            buf.writeVarLong(token);
            buf.writeBoolean(allowed);
            buf.writeVarInt(modules.size());
            modules.forEach((name, stats) -> {
                buf.writeUtf(name, 32);
                buf.writeVarInt(stats.entries());
                buf.writeVarInt(stats.weight());
                buf.writeVarInt(stats.capacity());
                buf.writeVarLong(stats.hits());
                buf.writeVarLong(stats.misses());
                buf.writeVarLong(stats.evictions());
                buf.writeVarLong(stats.invalidations());
            });
            buf.writeVarInt(metrics.size());
            metrics.forEach((key, value) -> {
                buf.writeUtf(key, 32);
                buf.writeVarLong(value);
            });
        }

        private static int count(FriendlyByteBuf buf, int max) {
            int size = buf.readVarInt();
            if (size < 0 || size > max) throw new DecoderException("Invalid cache snapshot size");
            return size;
        }

        private static State read(FriendlyByteBuf buf) {
            long token = buf.readVarLong();
            boolean allowed = buf.readBoolean();
            var modules = new LinkedHashMap<String, Stats>();
            for (int n = count(buf, 16); n > 0; n--) {
                modules.put(buf.readUtf(32), new Stats(buf.readVarInt(), buf.readVarInt(), buf.readVarInt(),
                    buf.readVarLong(), buf.readVarLong(), buf.readVarLong(), buf.readVarLong()));
            }
            var metrics = new LinkedHashMap<String, Long>();
            for (int n = count(buf, 64); n > 0; n--) metrics.put(buf.readUtf(32), buf.readVarLong());
            return new State(token, allowed, modules, metrics);
        }
    }

    public static void register(NetworkRegistry registry) {
        registry.bind(State.TYPE, State.CODEC, (packet, context) -> receiver.accept(packet));
        registry.bind(Request.TYPE, Request.CODEC, (packet, context) -> {
            if (!(context.player() instanceof ServerPlayer player) || packet.token() == 0
                || !player.connection.hasChannel(State.TYPE) || TrainRuntime.session(player).throttleMonitor()) return;
            boolean allowed = player.hasPermissions(2)
                || !player.server.isDedicatedServer() && player.server.isSingleplayerOwner(player.getGameProfile());
            NetworkGateway.reply(context, new State(packet.token(), allowed,
                allowed ? TrainRuntime.caches().snapshot() : Map.of(),
                allowed ? TrainRuntime.cacheMetrics() : Map.of()));
        });
    }
}
