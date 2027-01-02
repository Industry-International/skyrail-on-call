package com.xkmxz.skyrail_on_call.server.config;

import com.mojang.logging.LogUtils;
import com.xkmxz.skyrail_on_call.config.Config;
import com.xkmxz.skyrail_on_call.config.ConfigHistory;
import com.xkmxz.skyrail_on_call.network.NetworkProtocol;
import com.xkmxz.skyrail_on_call.network.NetworkRegistry;
import com.xkmxz.skyrail_on_call.server.network.NetworkGateway;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainRuntime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Consumer;
import javax.annotation.Nonnull;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.handling.IPayloadContext;

public final class ConfigPayload {
    public enum Result { READY, SAVED, CONFLICT, DENIED, INVALID, BUSY, FAILED, ROLLBACK_FAILED }

    public static final UUID EMPTY = new UUID(0, 0);
    private static Consumer<State> receiver = state -> {};

    public static void setClientHandler(Consumer<State> handler) {
        receiver = handler;
    }

    // 空补丁表示读取。字段名是完整的 TOML 键，值使用服务端定义的规范文本格式。
    public record Request(long token, String module, UUID revision, Map<String, String> changes)
        implements CustomPacketPayload {
        public static final Type<Request> TYPE = NetworkProtocol.CONFIG_REQUEST.type();
        private static final StreamCodec<FriendlyByteBuf, Request> CODEC = StreamCodec.of(
            (buf, packet) -> write(buf, packet.token, packet.module, packet.revision, packet.changes),
            buf -> new Request(buf.readLong(), buf.readUtf(32), buf.readUUID(), readFields(buf)));

        public Request {
            changes = Map.copyOf(changes);
            checkSize(module, changes);
        }

        @Override public @Nonnull Type<Request> type() { return TYPE; }
    }

    public record State(long token, String module, Result result, UUID revision, Map<String, String> values)
        implements CustomPacketPayload {
        public static final Type<State> TYPE = NetworkProtocol.CONFIG_STATE.type();
        private static final StreamCodec<FriendlyByteBuf, State> CODEC = StreamCodec.of(
            (buf, packet) -> {
                buf.writeEnum(packet.result);
                write(buf, packet.token, packet.module, packet.revision, packet.values);
            }, buf -> {
                var result = buf.readEnum(Result.class);
                return new State(buf.readLong(), buf.readUtf(32), result, buf.readUUID(), readFields(buf));
            });

        public State {
            values = Map.copyOf(values);
            checkSize(module, values);
        }

        @Override public @Nonnull Type<State> type() { return TYPE; }
    }

    private static void checkSize(String module, Map<String, String> fields) {
        if (module.length() > 32 || fields.size() > 64) throw new IllegalArgumentException("Invalid config header");
        int bytes = 128;
        for (var entry : fields.entrySet()) {
            if (entry.getKey().length() > 80 || entry.getValue().length() > 128)
                throw new IllegalArgumentException("Oversized configuration field");
            bytes += 4 + entry.getKey().getBytes(java.nio.charset.StandardCharsets.UTF_8).length
                + entry.getValue().getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
        }
        if (bytes > 16_384) throw new IllegalArgumentException("Oversized configuration packet");
    }

    private static void write(FriendlyByteBuf buf, long token, String module, UUID revision, Map<String, String> fields) {
        buf.writeLong(token);
        buf.writeUtf(module, 32);
        buf.writeUUID(revision);
        buf.writeVarInt(fields.size());
        fields.forEach((key, value) -> {
            buf.writeUtf(key, 80);
            buf.writeUtf(value, 128);
        });
    }

    private static Map<String, String> readFields(FriendlyByteBuf buf) {
        int count = buf.readVarInt();
        if (count < 0 || count > 64 || buf.readableBytes() > 16_384)
            throw new IllegalArgumentException("Invalid configuration payload size");
        var fields = new LinkedHashMap<String, String>();
        for (int i = 0; i < count; i++) {
            if (fields.put(buf.readUtf(80), buf.readUtf(128)) != null)
                throw new IllegalArgumentException("Duplicate configuration field");
        }
        return fields;
    }

    public static void register(NetworkRegistry registry) {
        registry.bind(Request.TYPE, Request.CODEC, ConfigPayload::handle);
        registry.bind(State.TYPE, State.CODEC, (state, context) -> receiver.accept(state));
    }

    static State error(Request request, Result result) {
        return new State(request.token, request.module, result, EMPTY, Map.of());
    }

    private static void handle(Request request, IPayloadContext context) {
        if (!(context.player() instanceof ServerPlayer player) || request.token == 0
            || !player.connection.hasChannel(State.TYPE)) return;
        boolean writing = !request.changes.isEmpty();
        boolean limited = TrainRuntime.session(player).throttleConfig(writing);
        var actor = ConfigHistory.Actor.player(player, "REMOTE_GUI", request.module);
        var session = ConfigHistory.session();
        var server = player.server;
        CompletableFuture<State> response;
        try {
            if (!player.hasPermissions(2) || !Config.remoteAdministration()) {
                response = CompletableFuture.completedFuture(error(request, Result.DENIED));
            } else if (limited) {
                response = CompletableFuture.completedFuture(error(request, Result.BUSY));
            } else {
                response = switch (request.module) {
                    case "history", "audit" -> ServerConfig.history(player, request);
                    default -> ServerConfig.handle(player, request);
                };
            }
        } catch (RuntimeException failure) {
            response = CompletableFuture.failedFuture(failure);
        }
        response.whenCompleteAsync((state, failure) -> {
            if (!ConfigHistory.active(session)) return;
            State reply = failure == null ? state : error(request, failureResult(failure));
            if (writing && !limited && reply.result != Result.SAVED && reply.result != Result.BUSY)
                ConfigHistory.rejected(session, actor, reply.result.name());
            if (server.getPlayerList().getPlayer(player.getUUID()) != player) return;
            if (request.changes.isEmpty() && (request.module.equals("history") || request.module.equals("audit"))
                && (!player.hasPermissions(4) || !Config.remoteAdministration())) reply = error(request, Result.DENIED);
            NetworkGateway.reply(context, reply);
        }, server);
    }

    public static Result failureResult(Throwable error) {
        while (error instanceof CompletionException && error.getCause() != null) error = error.getCause();
        if (error instanceof Config.Conflict) return Result.CONFLICT;
        if (error instanceof Config.PermissionDenied) return Result.DENIED;
        if (error instanceof IllegalArgumentException) return Result.INVALID;
        if (error instanceof RejectedExecutionException) return Result.BUSY;
        LogUtils.getLogger().warn("Configuration request failed", error);
        return error instanceof Config.RollbackFailure ? Result.ROLLBACK_FAILED : Result.FAILED;
    }

    private ConfigPayload() {}
}
