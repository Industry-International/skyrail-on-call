package com.xkmxz.skyrail_on_call.server.train.network;

import com.xkmxz.skyrail_on_call.Skyrail_on_call;
import com.xkmxz.skyrail_on_call.server.train.runtime.NetworkTraffic.Channel;
import com.xkmxz.skyrail_on_call.server.train.runtime.MonitorWorld;
import com.xkmxz.skyrail_on_call.server.train.runtime.PerformanceHistory;
import com.xkmxz.skyrail_on_call.server.train.runtime.PerformanceHistory.Sample;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainRuntime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import javax.annotation.Nonnull;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

public final class MonitorPayload {
    private static final UUID EMPTY = new UUID(0, 0);
    private static Consumer<State> receiver = state -> {};

    public record Request(long token, long after) implements CustomPacketPayload {
        private static final Type<Request> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(
            Skyrail_on_call.ID, "monitor_request"));
        private static final StreamCodec<FriendlyByteBuf, Request> CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_LONG, Request::token, ByteBufCodecs.VAR_LONG, Request::after, Request::new);

        @Override
        public @Nonnull Type<Request> type() {
            return TYPE;
        }
    }

    public record State(long token, UUID world, long now, int seconds, int mask, List<Sample> samples)
        implements CustomPacketPayload {
        private static final Type<State> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(
            Skyrail_on_call.ID, "monitor_state"));
        public static final StreamCodec<FriendlyByteBuf, State> CODEC = StreamCodec.ofMember(State::write, State::read);

        private void write(FriendlyByteBuf buf) {
            buf.writeLong(token);
            buf.writeUUID(world);
            buf.writeLong(now);
            buf.writeInt(seconds);
            buf.writeInt(mask);
            buf.writeInt(samples.size());
            for (var sample : samples) {
                buf.writeLong(sample.time());
                buf.writeInt(sample.trains());
                buf.writeInt(sample.temporary());
                for (int i = 0; i < PerformanceHistory.SERIES; i++) {
                    if ((mask & (1 << i)) == 0) continue;
                    buf.writeFloat(sample.means()[i]);
                    buf.writeFloat(sample.peaks()[i]);
                }
            }
        }

        private static State read(FriendlyByteBuf buf) {
            long token = buf.readLong();
            UUID world = buf.readUUID();
            long now = buf.readLong();
            int seconds = buf.readInt();
            int mask = buf.readInt();
            int size = buf.readInt();
            if (size < 0 || size > 3600) throw new IllegalArgumentException("Invalid monitor sample count");
            var samples = new ArrayList<Sample>(size);
            for (int n = 0; n < size; n++) {
                long time = buf.readLong();
                int trains = buf.readInt();
                int temporary = buf.readInt();
                float[] means = new float[PerformanceHistory.SERIES];
                float[] peaks = new float[PerformanceHistory.SERIES];
                for (int i = 0; i < means.length; i++) {
                    if ((mask & (1 << i)) == 0) continue;
                    means[i] = buf.readFloat();
                    peaks[i] = buf.readFloat();
                }
                samples.add(new Sample(time, trains, temporary, means, peaks));
            }
            return new State(token, world, now, seconds, mask, samples);
        }

        @Override
        public @Nonnull Type<State> type() {
            return TYPE;
        }
    }

    public static void setClientHandler(Consumer<State> handler) {
        receiver = handler;
    }

    public static int open(ServerPlayer player) {
        // 打开指令只发送界面信号，界面显示后再发出首个请求。
        PacketDistributor.sendToPlayer(player, new State(0, EMPTY, 0, 0, 0, List.of()));
        return 1;
    }

    public static void register(RegisterPayloadHandlersEvent event) {
        var registrar = event.registrar("1");
        registrar.playToClient(State.TYPE, Channel.HISTORY_STATE.measure(State.CODEC,
            state -> state.samples().isEmpty() ? Channel.HISTORY_EMPTY : Channel.HISTORY_STATE),
            (packet, context) -> receiver.accept(packet));
        registrar.playToServer(Request.TYPE, Channel.HISTORY_REQUEST.measure(Request.CODEC,
            request -> request.after() == 0 ? Channel.HISTORY_INITIAL : Channel.HISTORY_REQUEST), (request, context) -> {
            if (!(context.player() instanceof ServerPlayer player) || request.token() == 0) return;
            var history = TrainRuntime.timings().history();
            if (!history.allowRequest(player)) return;
            if (!player.hasPermissions(2)) {
                context.reply(new State(request.token(), EMPTY, 0, -1, 0, List.of()));
                return;
            }
            long now = System.currentTimeMillis();
            long after = request.after() > now ? 0 : request.after();
            context.reply(new State(request.token(), MonitorWorld.id(player.server), now, history.seconds(),
                history.mask(), history.since(after)));
        });
    }
}
