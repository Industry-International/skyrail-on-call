package com.xkmxz.skyrail_on_call.server.train.network;

import com.xkmxz.skyrail_on_call.config.Config;
import com.xkmxz.skyrail_on_call.network.NetworkProtocol;
import com.xkmxz.skyrail_on_call.network.NetworkRegistry;
import com.xkmxz.skyrail_on_call.server.network.BroadcastScheduler.Budget;
import com.xkmxz.skyrail_on_call.server.network.NetworkGateway;
import com.xkmxz.skyrail_on_call.server.network.NetworkDiagnostics.Details;
import com.xkmxz.skyrail_on_call.server.network.NetworkDiagnostics.Metric;
import com.xkmxz.skyrail_on_call.server.train.runtime.NetworkTraffic.Channel;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainRuntime;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;

public final class DiagnosticsPayload {
    private DiagnosticsPayload() {}

    private static Consumer<State> receiver = state -> {};

    public static void setClientHandler(Consumer<State> handler) {
        receiver = handler;
    }

    public record Request(long token, boolean details) implements CustomPacketPayload {
        private static final Type<Request> TYPE = NetworkProtocol.DIAGNOSTICS_REQUEST.type();
        private static final StreamCodec<FriendlyByteBuf, Request> CODEC =
            StreamCodec.composite(ByteBufCodecs.VAR_LONG, Request::token, ByteBufCodecs.BOOL, Request::details, Request::new);

        @Override public @Nonnull Type<Request> type() { return TYPE; }
    }

    public record Hotspot(Channel channel, long bytes, long packets, long peak, int largest) {}

    public record Report(int deliveries, int kib, int delay, Budget budget, boolean enabled,
                         long broadcasts, long recipients, List<Hotspot> rows) {
        private static Report capture() {
            var snapshot = TrainRuntime.traffic().snapshot();
            var rows = new ArrayList<Hotspot>();
            if (snapshot != null) {
                for (var channel : snapshot.busiest()) {
                    int i = channel.ordinal();
                    rows.add(new Hotspot(channel, snapshot.bytes()[i], snapshot.packets()[i],
                        snapshot.peaks()[i], snapshot.largest()[i]));
                }
            }
            return new Report(Config.runtime(Config.BROADCAST_DELIVERIES), Config.runtime(Config.BROADCAST_KIB),
                Config.runtime(Config.BROADCAST_DELAY), TrainRuntime.syncQueue().budget(), snapshot != null,
                snapshot == null ? 0 : snapshot.broadcasts(), snapshot == null ? 0 : snapshot.recipients(), List.copyOf(rows));
        }
    }

    public record State(long token, boolean allowed, @Nullable Report report, @Nullable Details details) implements CustomPacketPayload {
        private static final Type<State> TYPE = NetworkProtocol.DIAGNOSTICS_STATE.type();
        private static final StreamCodec<FriendlyByteBuf, State> CODEC = StreamCodec.ofMember(State::write, State::read);

        @Override public @Nonnull Type<State> type() { return TYPE; }

        private void write(FriendlyByteBuf buf) {
            buf.writeVarLong(token);
            buf.writeBoolean(allowed);
            buf.writeBoolean(details != null);
            if (details != null) {
                for (long value : details.values()) buf.writeVarLong(value);
            }
            buf.writeBoolean(report != null);
            if (report == null) return;
            buf.writeVarInt(report.deliveries);
            buf.writeVarInt(report.kib);
            buf.writeVarInt(report.delay);
            var budget = report.budget;
            buf.writeVarInt(budget.queued());
            buf.writeVarInt(budget.oldest());
            buf.writeVarLong(budget.limitedTicks());
            buf.writeVarLong(budget.forced());
            buf.writeVarLong(budget.peakDeliveries());
            buf.writeVarLong(budget.peakBytes());
            buf.writeVarLong(budget.spawns());
            buf.writeVarLong(budget.edits());
            buf.writeVarLong(budget.owners());
            buf.writeVarLong(budget.removals());
            buf.writeBoolean(report.enabled);
            buf.writeVarLong(report.broadcasts);
            buf.writeVarLong(report.recipients);
            buf.writeVarInt(report.rows.size());
            for (var row : report.rows) {
                buf.writeEnum(row.channel);
                buf.writeVarLong(row.bytes);
                buf.writeVarLong(row.packets);
                buf.writeVarLong(row.peak);
                buf.writeVarInt(row.largest);
            }
        }

        private static State read(FriendlyByteBuf buf) {
            long token = buf.readVarLong();
            boolean allowed = buf.readBoolean();
            Details details = null;
            if (buf.readBoolean()) {
                long[] values = new long[Metric.values().length];
                for (int i = 0; i < values.length; i++) values[i] = buf.readVarLong();
                details = new Details(values);
            }
            if (!buf.readBoolean()) return new State(token, allowed, null, details);
            int deliveries = buf.readVarInt();
            int kib = buf.readVarInt();
            int delay = buf.readVarInt();
            var budget = new Budget(buf.readVarInt(), buf.readVarInt(), buf.readVarLong(), buf.readVarLong(),
                buf.readVarLong(), buf.readVarLong(), buf.readVarLong(), buf.readVarLong(), buf.readVarLong(), buf.readVarLong());
            boolean enabled = buf.readBoolean();
            long broadcasts = buf.readVarLong();
            long recipients = buf.readVarLong();
            int count = buf.readVarInt();
            if (count < 0 || count > 5) throw new IllegalArgumentException("Invalid hotspot count");
            var rows = new ArrayList<Hotspot>(count);
            for (int i = 0; i < count; i++) {
                rows.add(new Hotspot(buf.readEnum(Channel.class), buf.readVarLong(), buf.readVarLong(),
                    buf.readVarLong(), buf.readVarInt()));
            }
            var report = new Report(deliveries, kib, delay, budget, enabled, broadcasts, recipients, List.copyOf(rows));
            return new State(token, allowed, report, details);
        }
    }

    public static void register(NetworkRegistry registry) {
        registry.bind(State.TYPE, State.CODEC, (state, context) -> receiver.accept(state));
        registry.bind(Request.TYPE, Request.CODEC, (request, context) -> {
            if (!(context.player() instanceof ServerPlayer player) || request.token == 0) return;
            var session = TrainRuntime.session(player);
            if (session.throttleMonitor()) return;
            boolean allowed = player.hasPermissions(2);
            var report = allowed && !request.details ? Report.capture() : null;
            var details = allowed && request.details ? TrainRuntime.traffic().diagnostics.snapshot() : null;
            NetworkGateway.reply(context, new State(request.token, allowed, report, details));
        });
    }
}
