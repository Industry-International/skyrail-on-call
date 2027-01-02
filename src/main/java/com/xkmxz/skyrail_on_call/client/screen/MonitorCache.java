package com.xkmxz.skyrail_on_call.client.screen;

import com.mojang.logging.LogUtils;
import com.xkmxz.skyrail_on_call.cache.CacheFiles;
import com.xkmxz.skyrail_on_call.server.train.cache.MemoryCache.Stats;
import com.xkmxz.skyrail_on_call.config.CacheDirectories;
import com.xkmxz.skyrail_on_call.server.train.network.MonitorPayload.Combined;
import com.xkmxz.skyrail_on_call.server.train.network.MonitorPayload.State;
import com.xkmxz.skyrail_on_call.server.train.runtime.PerformanceHistory;
import com.xkmxz.skyrail_on_call.server.train.runtime.PerformanceHistory.Sample;
import io.netty.buffer.Unpooled;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicLong;
import javax.annotation.Nullable;
import net.minecraft.client.Minecraft;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.level.storage.LevelResource;

final class MonitorCache {
    private final Path file;
    private final ClientCacheIo io = new ClientCacheIo("Skyrail monitor cache");

    void close() {
        io.close();
    }

    private volatile int entries = -1;
    private final AtomicLong hits = new AtomicLong();
    private final AtomicLong misses = new AtomicLong();
    private final AtomicLong invalidations = new AtomicLong();

    Stats stats() {
        return new Stats(entries, entries, 1, hits.get(), misses.get(), 0, invalidations.get());
    }

    int queued() {
        return io.queued();
    }

    MonitorCache(Minecraft client) {
        var server = client.getSingleplayerServer();
        String key;
        if (server != null) {
            key = "local/" + server.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize();
        } else if (client.getConnection() != null
            && client.getConnection().getConnection().getRemoteAddress() instanceof InetSocketAddress address) {
            String ip = address.getAddress() == null ? address.getHostString() : address.getAddress().getHostAddress();
            key = "remote/[" + ip + "]:" + address.getPort();
        } else {
            file = null;
            return;
        }
        var name = UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8));
        file = CacheDirectories.monitor().resolve(name + ".bin");
    }

    CompletableFuture<State> load() {
        if (file == null) return CompletableFuture.completedFuture(null);
        return io.submit(() -> {
            State state = read();
            if (!io.active()) return null;
            entries = state == null ? 0 : 1;
            if (state == null) misses.incrementAndGet();
            else hits.incrementAndGet();
            return state;
        });
    }

    @Nullable
    private State read() {
        if (CacheFiles.busy(file)) return null;
        Path source = source();
        if (!io.active()) return null;
        if (!Files.isRegularFile(source)) return null;
        try {
            if (Files.size(source) > 512_000) throw new IOException("Oversized monitor cache");
            var buf = new FriendlyByteBuf(Unpooled.wrappedBuffer(Files.readAllBytes(source)));
            try {
                // 旧格式以 long 类型的 token 1 开头，新格式使用独立版本前缀。
                boolean combined = buf.getUnsignedByte(0) == 2;
                if (combined) buf.skipBytes(1);
                var cached = combined ? Combined.CODEC.decode(buf).state() : State.CODEC.decode(buf);
                if (buf.isReadable() || cached.token() != 1 || cached.seconds() <= 0 || cached.samples().isEmpty()
                    || (cached.mask() & (1 << PerformanceHistory.TOTAL)) == 0
                    || cached.mask() >>> PerformanceHistory.SERIES != 0) {
                    throw new IOException("Invalid monitor cache header");
                }
                long previous = 0;
                for (Sample sample : cached.samples()) {
                    if (sample.time() <= previous || sample.time() > cached.now()
                        || sample.temporary() < 0 || sample.temporary() > sample.trains()) {
                        throw new IOException("Invalid monitor sample");
                    }
                    previous = sample.time();
                    for (int i = 0; i < sample.means().length; i++) {
                        if (!(sample.means()[i] >= 0 && sample.means()[i] <= sample.peaks()[i]
                            && Float.isFinite(sample.peaks()[i]))) throw new IOException("Invalid timing");
                    }
                }
                return cached;
            } finally {
                buf.release();
            }
        } catch (IOException | RuntimeException error) {
            LogUtils.getLogger().warn("Skipping unreadable monitor cache {}", source, error);
            invalidations.incrementAndGet();
            delete(source);
            return null;
        }
    }

    private Path source() {
        if (Files.exists(file)) return file;
        Path legacy = CacheDirectories.legacyMonitor(file);
        if (!Files.isRegularFile(legacy, java.nio.file.LinkOption.NOFOLLOW_LINKS)) return file;
        try {
            Files.createDirectories(file.getParent());
            CacheFiles.tryModify(file, () -> {
                if (!io.active()) return false;
                Files.move(legacy, file);
                return true;
            });
            return file;
        } catch (IOException ignored) {
            return Files.exists(file) ? file : legacy;
        }
    }

    void discard() {
        if (file == null) return;
        io.execute(() -> {
            if (CacheFiles.busy(file)) return;
            var source = source();
            if (delete(source) && entries == 1) invalidations.incrementAndGet();
            entries = Files.isRegularFile(source) ? 1 : 0;
        });
    }

    private boolean delete(Path source) {
        try {
            return CacheFiles.tryModify(file, () -> io.active() && Files.deleteIfExists(source));
        } catch (IOException | SecurityException error) {
            LogUtils.getLogger().warn("Cannot discard monitor cache {}", source, error);
            return false;
        }
    }

    void save(State live, List<Sample> samples) {
        if (file == null) return;
        var snapshot = new State(1, live.world(), live.now(), live.seconds(), live.mask(), samples);
        io.execute(() -> {
            var buf = new FriendlyByteBuf(Unpooled.buffer());
            try {
                buf.writeByte(2);
                Combined.CODEC.encode(buf, new Combined(snapshot, false));
                Files.createDirectories(file.getParent());
                var temp = Files.createTempFile(file.getParent(), "monitor-", ".tmp");
                try {
                    try (var stream = Files.newOutputStream(temp)) {
                        buf.readBytes(stream, buf.readableBytes());
                    }
                    boolean saved = CacheFiles.tryModify(file, () -> {
                        if (!io.active()) return false;
                        try {
                            Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                        } catch (AtomicMoveNotSupportedException ignored) {
                            if (!io.active()) return false;
                            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
                        }
                        return true;
                    });
                    if (saved) entries = 1;
                } finally {
                    Files.deleteIfExists(temp);
                }
            } catch (IOException error) {
                LogUtils.getLogger().warn("Cannot save monitor cache {}", file, error);
            } finally {
                buf.release();
            }
        });
    }
}
