package com.xkmxz.skyrail_on_call.server.train.network;

import com.xkmxz.skyrail_on_call.network.NetworkProtocol;
import com.xkmxz.skyrail_on_call.network.NetworkRegistry;
import com.xkmxz.skyrail_on_call.server.network.NetworkGateway;
import com.xkmxz.skyrail_on_call.server.train.runtime.PreviewTimings;
import com.xkmxz.skyrail_on_call.server.train.runtime.PreviewTimings.Metrics;
import com.xkmxz.skyrail_on_call.server.train.runtime.PreviewTimings.Report;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainRuntime;
import java.util.function.Consumer;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;

public final class PreviewPayload {
    private PreviewPayload() {}

    private static Consumer<State> receiver = state -> {};

    public static void setClientHandler(Consumer<State> handler) {
        receiver = handler;
    }

    public record Request(long token) implements CustomPacketPayload {
        private static final Type<Request> TYPE = NetworkProtocol.PREVIEW_REQUEST.type();
        private static final StreamCodec<FriendlyByteBuf, Request> CODEC =
            StreamCodec.composite(ByteBufCodecs.VAR_LONG, Request::token, Request::new);

        @Override public @Nonnull Type<Request> type() { return TYPE; }
    }

    public record State(long token, boolean allowed, @Nullable Report report) implements CustomPacketPayload {
        private static final Type<State> TYPE = NetworkProtocol.PREVIEW_STATE.type();
        private static final StreamCodec<FriendlyByteBuf, State> CODEC = StreamCodec.ofMember(State::write, State::read);

        @Override public @Nonnull Type<State> type() { return TYPE; }

        private static void writeMetrics(FriendlyByteBuf buf, Metrics data) {
            buf.writeVarLong(data.nanos());
            buf.writeVarLong(data.searches());
            buf.writeVarLong(data.candidates());
            buf.writeVarLong(data.geometryNanos());
        }

        private static Metrics readMetrics(FriendlyByteBuf buf) {
            return new Metrics(buf.readVarLong(), buf.readVarLong(), buf.readVarLong(), buf.readVarLong());
        }

        private void write(FriendlyByteBuf buf) {
            buf.writeVarLong(token);
            buf.writeBoolean(allowed);
            buf.writeBoolean(report != null);
            if (report == null) return;
            buf.writeVarLong(report.requests());
            writeMetrics(buf, report.totals());
            writeMetrics(buf, report.peaks());
            buf.writeVarLong(report.busiestTick());
            for (long peak : report.tickPeaks()) buf.writeVarLong(peak);
        }

        private static State read(FriendlyByteBuf buf) {
            long token = buf.readVarLong();
            boolean allowed = buf.readBoolean();
            if (!buf.readBoolean()) return new State(token, allowed, null);
            long count = buf.readVarLong();
            Metrics totals = readMetrics(buf);
            Metrics peaks = readMetrics(buf);
            long busiest = buf.readVarLong();
            long[] series = new long[PreviewTimings.WINDOW];
            for (int i = 0; i < series.length; i++) series[i] = buf.readVarLong();
            return new State(token, allowed, new Report(count, totals, peaks, busiest, series));
        }
    }

    public static void register(NetworkRegistry registry) {
        registry.bind(State.TYPE, State.CODEC, (packet, context) -> receiver.accept(packet));
        registry.bind(Request.TYPE, Request.CODEC, (packet, context) -> {
            if (!(context.player() instanceof ServerPlayer player) || packet.token == 0
                || TrainRuntime.session(player).throttleMonitor()) return;
            boolean allowed = player.hasPermissions(2);
            NetworkGateway.reply(context, new State(packet.token, allowed,
                allowed ? TrainRuntime.timings().previews.snapshot() : null));
        });
    }
}
