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
import java.util.function.BiConsumer;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;

public final class MonitorPayload {
    private static final UUID EMPTY = new UUID(0, 0);
    private static BiConsumer<State, Boolean> receiver = (state, resumed) -> {};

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

    public record Resume(long token, UUID world, long now, int seconds, int mask, long after) implements CustomPacketPayload {
        public static final Type<Resume> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(
            Skyrail_on_call.ID, "monitor_resume"));
        private static final StreamCodec<FriendlyByteBuf, Resume> CODEC = StreamCodec.ofMember(Resume::write,
            buf -> new Resume(buf.readVarLong(), buf.readUUID(), buf.readLong(), buf.readInt(), buf.readInt(), buf.readLong()));

        private void write(FriendlyByteBuf buf) {
            buf.writeVarLong(token);
            buf.writeUUID(world);
            buf.writeLong(now);
            buf.writeInt(seconds);
            buf.writeInt(mask);
            buf.writeLong(after);
        }

        @Override
        public @Nonnull Type<Resume> type() {
            return TYPE;
        }
    }

    // 用通道区分命中和全量回退，两者都复用原有响应编码。
    public record Resumed(State state) implements CustomPacketPayload {
        public static final Type<Resumed> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(
            Skyrail_on_call.ID, "monitor_resumed"));
        private static final StreamCodec<FriendlyByteBuf, Resumed> CODEC = StreamCodec.of(
            (buf, packet) -> State.CODEC.encode(buf, packet.state), buf -> new Resumed(State.CODEC.decode(buf)));

        @Override
        public @Nonnull Type<Resumed> type() {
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
                samples.add(new Sample(time, trains, temporary, means, peaks, -1, -1));
            }
            return new State(token, world, now, seconds, mask, samples);
        }

        @Override
        public @Nonnull Type<State> type() {
            return TYPE;
        }
    }

    // 使用独立可选通道，旧连接仍按原有 State / Resumed 编码收发。
    public record Combined(State state, boolean resumed) implements CustomPacketPayload {
        private static final Type<Combined> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(
            Skyrail_on_call.ID, "monitor_combined"));
        public static final StreamCodec<FriendlyByteBuf, Combined> CODEC =
            StreamCodec.ofMember(Combined::write, Combined::read);

        private void write(FriendlyByteBuf buf) {
            buf.writeBoolean(resumed);
            State.CODEC.encode(buf, state);
            for (var sample : state.samples()) {
                buf.writeFloat(sample.up());
                buf.writeFloat(sample.down());
            }
        }

        private static Combined read(FriendlyByteBuf buf) {
            boolean resumed = buf.readBoolean();
            var state = State.CODEC.decode(buf);
            var samples = new ArrayList<Sample>(state.samples().size());
            for (var sample : state.samples()) {
                float up = buf.readFloat();
                float down = buf.readFloat();
                if (!(up == -1 && down == -1) && !(Float.isFinite(up) && Float.isFinite(down) && up >= 0 && down >= 0))
                    throw new IllegalArgumentException("Invalid monitor rates");
                samples.add(new Sample(sample.time(), sample.trains(), sample.temporary(), sample.means(),
                    sample.peaks(), up, down));
            }
            return new Combined(new State(state.token(), state.world(), state.now(), state.seconds(), state.mask(),
                samples), resumed);
        }

        @Override
        public @Nonnull Type<Combined> type() {
            return TYPE;
        }
    }

    public static void setClientHandler(BiConsumer<State, Boolean> handler) {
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
            (packet, context) -> receiver.accept(packet, false));
        registrar.playToServer(Request.TYPE, Channel.HISTORY_REQUEST.measure(Request.CODEC,
            request -> request.after() == 0 ? Channel.HISTORY_INITIAL : Channel.HISTORY_REQUEST),
            (request, context) -> reply(context, request.token(), request.after(), null));
        var optional = registrar.optional();
        optional.playToServer(Resume.TYPE, Channel.HISTORY_INITIAL.measure(Resume.CODEC),
            (request, context) -> reply(context, request.token(), request.after(), request));
        optional.playToClient(Combined.TYPE, Channel.HISTORY_STATE.measure(Combined.CODEC,
            packet -> packet.state.samples().isEmpty() ? Channel.HISTORY_EMPTY : Channel.HISTORY_STATE),
            (packet, context) -> receiver.accept(packet.state, packet.resumed));
        optional.playToClient(Resumed.TYPE, Channel.HISTORY_STATE.measure(Resumed.CODEC,
            packet -> packet.state.samples().isEmpty() ? Channel.HISTORY_EMPTY : Channel.HISTORY_STATE),
            (packet, context) -> receiver.accept(packet.state, true));
    }

    private static void reply(IPayloadContext context, long token, long after, @Nullable Resume resume) {
        if (!(context.player() instanceof ServerPlayer player) || token == 0) return;
        var history = TrainRuntime.timings().history();
        if (history.shouldThrottle(player)) return;
        if (!player.hasPermissions(2)) {
            context.reply(new State(token, EMPTY, 0, -1, 0, List.of()));
            return;
        }
        long now = System.currentTimeMillis();
        history.discardFutureHistory(now);
        UUID world = MonitorWorld.id(player.server);
        boolean matched = resume != null && player.connection.hasChannel(Resumed.TYPE)
            && world.equals(resume.world()) && resume.seconds() == history.seconds() && resume.mask() == history.mask()
            && after > 0 && after <= resume.now() && resume.now() <= now && history.containsSample(after);
        if (after > now || resume != null && !matched) after = 0;
        var state = new State(token, world, now, history.seconds(), history.mask(), history.since(after));
        if (player.connection.hasChannel(Combined.TYPE)) context.reply(new Combined(state, matched));
        else context.reply(matched ? new Resumed(state) : state);
    }
}
