package com.xkmxz.skyrail_on_call.server.train.runtime;

import com.google.common.collect.MapMaker;
import com.mojang.logging.LogUtils;
import com.simibubi.create.content.trains.entity.AddTrainPacket;
import com.simibubi.create.content.trains.entity.RemoveTrainPacket;
import io.netty.buffer.ByteBuf;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.minecraft.network.chat.Component;
import java.util.concurrent.TimeUnit;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import org.slf4j.Logger;

/** 统计成功编解码的云轨载荷和云轨触发的 Create 列车广播。服务端解码上行、编码下行，本地直连可能跳过编解码。 */
public final class NetworkTraffic {
    private static final Logger LOGGER = LogUtils.getLogger();
    public static final int WINDOW = 60;

    public enum Group { MAP, EDITOR, DRIVE, MONITOR, GENERATION, OTHER, CREATE }

    public enum Channel {
        NAV_REQUEST(Group.MAP, true), NAV_STATE(Group.MAP, false), NAV_DELTA(Group.MAP, false),
        EDIT_ACTION(Group.EDITOR, true), EDIT_STATE(Group.EDITOR, false), EDIT_REPLY(Group.EDITOR, false),
        PHYSICS_INPUT(Group.DRIVE, true), PHYSICS_STATE(Group.DRIVE, false),
        CRUISE(Group.DRIVE, true), STATION(Group.DRIVE, true),
        HISTORY_REQUEST(Group.MONITOR, true), HISTORY_INITIAL(Group.MONITOR, true), HISTORY_STATE(Group.MONITOR, false),
        HISTORY_EMPTY(Group.MONITOR, false),
        TRAFFIC_REQUEST(Group.MONITOR, true), TRAFFIC_STATE(Group.MONITOR, false),
        GENERATION_REQUEST(Group.GENERATION, true), GENERATION_STATE(Group.GENERATION, false),
        CLAIM_SEARCH(Group.OTHER, true), SETTINGS(Group.OTHER, true), CAPTURE(Group.OTHER, true),
        CAPTURE_CORNER(Group.OTHER, true), EXPANSION_CORNER(Group.OTHER, true), BINDING(Group.OTHER, false),
        CREATE_ADD(Group.CREATE, false), CREATE_REMOVE(Group.CREATE, false);

        public final Group group;
        public final boolean upload;

        Channel(Group group, boolean upload) {
            this.group = group;
            this.upload = upload;
        }

        public Component displayName() {
            return Component.literal(upload ? "↑ " : "↓ ")
                .append(Component.translatable("skyrail_on_call.monitor.channel." + name().toLowerCase(Locale.ROOT)))
                .append(" · " + name());
        }

        public <B extends ByteBuf, T> StreamCodec<B, T> measure(StreamCodec<B, T> codec,
                                                              java.util.function.Function<T, Channel> classify) {
            if (upload) {
                return StreamCodec.of(codec, buffer -> {
                    int start = buffer.readerIndex();
                    T value = codec.decode(buffer);
                    TrainRuntime.traffic().record(classify.apply(value), buffer.readerIndex() - start);
                    return value;
                });
            }
            return StreamCodec.of((buffer, value) -> {
                int start = buffer.writerIndex();
                codec.encode(buffer, value);
                TrainRuntime.traffic().record(classify.apply(value), buffer.writerIndex() - start);
            }, codec);
        }
    }

    private static final Channel[] CHANNELS = Channel.values();

    // traffic_state 固定为旧版的前 24 个通道。
    public static final int LEGACY_CHANNELS = Channel.CREATE_ADD.ordinal();

    public record Snapshot(long[] up, long[] down, long[] bytes, long[] packets, int[] largest,
                           long[] peaks, long broadcasts, long recipients) {
        public List<Channel> busiest() {
            return Arrays.stream(CHANNELS)
                .filter(channel -> channel.ordinal() < packets.length && packets[channel.ordinal()] > 0)
                .sorted(Comparator.comparingLong((Channel channel) -> bytes[channel.ordinal()]).reversed())
                .limit(5).toList();
        }

        public Snapshot(long broadcasts, long recipients, int channels) {
            this(new long[WINDOW], new long[WINDOW], new long[channels], new long[channels],
                new int[channels], new long[channels], broadcasts, recipients);
        }
    }

    private static final class Bucket {
        long second = Long.MIN_VALUE;
        final long[] bytes = new long[CHANNELS.length];
        final long[] packets = new long[CHANNELS.length];
        final int[] largest = new int[CHANNELS.length];
        long broadcasts;
        long recipients;

        void reset(long timestamp) {
            second = timestamp;
            Arrays.fill(bytes, 0);
            Arrays.fill(packets, 0);
            Arrays.fill(largest, 0);
            broadcasts = recipients = 0;
        }
    }

    // 当前秒仍在写入，查询只返回此前完整的 60 秒。
    private final Bucket[] ring = new Bucket[WINDOW + 1];
    // 弱键按实例匹配，避免把同一辆车的其他 Create 同步计入云轨广播。
    private final Map<CustomPacketPayload, Channel> broadcasts = new MapMaker().weakKeys().makeMap();
    // 所有查看者共享同一秒的只读快照，按需创建，关闭统计时作废全部游标。
    public record Frame(long cursor, long second, Snapshot snapshot) {}
    private final Frame[] frames = new Frame[WINDOW];
    private long cursor;
    // 编码发生在网络线程，调度时只读取最近一次大小，避免为估算重复编码。
    private volatile int addSize = 4096;
    private volatile int removeSize = 16;
    private volatile boolean enabled;

    public int estimatedSize(boolean add) {
        return add ? addSize : removeSize;
    }

    private long intervalUp;
    private long intervalDown;
    private boolean completeInterval;

    record Rates(float up, float down) {}

    // 仅由 ECS 历史采样器结算，独立于网络详情页的滚动窗口。
    synchronized Rates finishInterval(long elapsedNanos) {
        double seconds = elapsedNanos / 1_000_000_000.0;
        var rates = completeInterval && enabled && seconds > 0
            ? new Rates((float) (intervalUp / seconds), (float) (intervalDown / seconds))
            : new Rates(-1, -1);
        intervalUp = 0;
        intervalDown = 0;
        completeInterval = enabled;
        return rates;
    }

    public void track(CustomPacketPayload packet) {
        if (!enabled) return;
        if (packet instanceof AddTrainPacket) broadcasts.put(packet, Channel.CREATE_ADD);
        else if (packet instanceof RemoveTrainPacket) broadcasts.put(packet, Channel.CREATE_REMOVE);
    }

    public static <B extends ByteBuf, T extends CustomPacketPayload> StreamCodec<B, T> measureBroadcast(
        StreamCodec<B, T> codec) {
        return StreamCodec.of((buffer, packet) -> {
            int start = buffer.writerIndex();
            codec.encode(buffer, packet);
            NetworkTraffic traffic = TrainRuntime.traffic();
            if (!traffic.enabled) return;
            Channel channel = traffic.broadcasts.get(packet);
            if (channel != null) {
                int size = buffer.writerIndex() - start;
                if (channel == Channel.CREATE_ADD) traffic.addSize = size;
                else traffic.removeSize = size;
                traffic.record(channel, size);
            }
        }, codec);
    }

    NetworkTraffic() {
        Arrays.setAll(ring, i -> new Bucket());
    }

    void configure(boolean active) {
        if (active == enabled) return;
        synchronized (this) {
            enabled = active;
            completeInterval = false;
            intervalUp = 0;
            intervalDown = 0;
            if (!active) {
                broadcasts.clear();
                addSize = 4096;
                removeSize = 16;
                Arrays.fill(frames, null);
                for (Bucket bucket : ring) bucket.reset(Long.MIN_VALUE);
            }
        }
    }

    private Bucket current() {
        long now = TimeUnit.NANOSECONDS.toSeconds(System.nanoTime());
        Bucket bucket = ring[Math.floorMod(now, ring.length)];
        if (bucket.second != now) bucket.reset(now);
        return bucket;
    }

    private synchronized void record(Channel channel, int size) {
        if (!enabled) return;
        Bucket bucket = current();
        int i = channel.ordinal();
        if (channel.upload) intervalUp += size;
        else intervalDown += size;
        bucket.bytes[i] += size;
        bucket.packets[i]++;
        bucket.largest[i] = Math.max(bucket.largest[i], size);
    }

    public synchronized void broadcast(int tick, String event, java.util.UUID train, int players) {
        if (!enabled) return;
        Bucket bucket = current();
        bucket.broadcasts++;
        bucket.recipients += players;
        LOGGER.debug("Create broadcast tick={} event={} train={} players={}", tick, event, train, players);
    }

    @javax.annotation.Nullable
    public synchronized Frame frame(long requested) {
        if (!enabled) return null;
        Frame frame = frames[Math.floorMod(requested, WINDOW)];
        return frame != null && frame.cursor == requested ? frame : null;
    }

    @javax.annotation.Nullable
    public synchronized Frame latest() {
        if (!enabled) return null;
        long now = TimeUnit.NANOSECONDS.toSeconds(System.nanoTime());
        Frame latest = frame(cursor);
        if (latest == null || latest.second != now) {
            latest = new Frame(++cursor, now, snapshot(true, now - WINDOW));
            frames[Math.floorMod(cursor, WINDOW)] = latest;
        }
        return latest;
    }

    public synchronized Snapshot snapshot(boolean includeCreate) {
        if (!enabled) return null;
        if (includeCreate) {
            Frame current = latest();
            return current == null ? null : current.snapshot();
        }
        return snapshot(false, TimeUnit.NANOSECONDS.toSeconds(System.nanoTime()) - WINDOW);
    }

    private Snapshot snapshot(boolean includeCreate, long first) {
        var result = new Snapshot(0, 0, includeCreate ? CHANNELS.length : LEGACY_CHANNELS);
        long events = 0;
        long recipients = 0;
        for (int second = 0; second < WINDOW; second++) {
            long time = first + second;
            Bucket bucket = ring[Math.floorMod(time, ring.length)];
            if (bucket.second != time) continue;
            events += bucket.broadcasts;
            recipients += bucket.recipients;
            for (int i = 0; i < result.bytes.length; i++) {
                long[] series = CHANNELS[i].upload ? result.up : result.down;
                series[second] += bucket.bytes[i];
                result.bytes[i] += bucket.bytes[i];
                result.packets[i] += bucket.packets[i];
                result.largest[i] = Math.max(result.largest[i], bucket.largest[i]);
                result.peaks[i] = Math.max(result.peaks[i], bucket.bytes[i]);
            }
        }
        return new Snapshot(result.up, result.down, result.bytes, result.packets, result.largest,
            result.peaks, events, recipients);
    }
}
