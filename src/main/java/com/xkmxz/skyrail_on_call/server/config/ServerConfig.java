package com.xkmxz.skyrail_on_call.server.config;

import com.xkmxz.skyrail_on_call.config.Config;
import com.xkmxz.skyrail_on_call.config.ConfigHistory;
import com.xkmxz.skyrail_on_call.server.network.SnapshotPolicy;
import com.xkmxz.skyrail_on_call.server.config.ConfigPayload.Request;
import com.xkmxz.skyrail_on_call.server.config.ConfigPayload.Result;
import com.xkmxz.skyrail_on_call.server.config.ConfigPayload.State;
import java.nio.charset.StandardCharsets;
import com.xkmxz.skyrail_on_call.config.TrainGeneration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.common.ModConfigSpec.ConfigValue;

/** 仅由逻辑服务端处理。模块按权限拆分，避免普通管理员读写拆车策略。 */
public final class ServerConfig {
    private record Module(int permission, Map<String, ConfigValue<?>> fields) {}
    private static final Map<String, Module> MODULES = register();

    private static Map<String, Module> register() {
        var modules = new LinkedHashMap<String, Module>();
        for (var value : Config.remoteFields()) {
            String key = String.join(".", value.getPath());
            String name = Config.remoteModule(value);
            int permission = switch (name) {
                case "temporaryTrain", "trainClaims" -> 2;
                default -> 3;
            };
            var module = modules.computeIfAbsent(name, ignored -> new Module(permission, new TreeMap<>()));
            if (module.fields.put(key, value) != null) throw new IllegalStateException(key);
        }
        return Map.copyOf(modules);
    }

    private static String format(Object value) {
        return value instanceof Enum<?> option ? option.name() : value.toString();
    }

    private static Object parse(ConfigValue<?> field, String text) {
        Object parsed = switch (field.getDefault()) {
            case Integer ignored -> Integer.valueOf(text);
            case Double ignored -> {
                double number = Double.parseDouble(text);
                if (!Double.isFinite(number)) throw new IllegalArgumentException();
                yield number;
            }
            case Boolean ignored -> {
                if (!text.equals("true") && !text.equals("false")) throw new IllegalArgumentException();
                yield Boolean.valueOf(text);
            }
            case Config.StationMode ignored -> Config.StationMode.valueOf(text);
            case String ignored -> {
                var id = ResourceLocation.tryParse(text);
                if (id == null || !BuiltInRegistries.ITEM.containsKey(id) || BuiltInRegistries.ITEM.get(id) == Items.AIR)
                    throw new IllegalArgumentException();
                yield id.toString();
            }
            default -> throw new IllegalArgumentException();
        };
        if (!field.getSpec().test(parsed)) throw new IllegalArgumentException();
        return parsed;
    }

    private static <T> String stage(ConfigValue<T> field, String text, ArrayList<Config.Change> updates) {
        // 限定为字段默认值的实际类型，枚举、整数和小数均不可混用。
        @SuppressWarnings("unchecked")
        T value = (T) field.getDefault().getClass().cast(parse(field, text));
        if (!value.equals(field.get())) updates.add(Config.change(field, value));
        return format(value);
    }

    private static boolean valid(String module, Map<String, String> draft) {
        return switch (module) {
            case "safety" -> Integer.parseInt(draft.get("safety.slowDistance"))
                > Integer.parseInt(draft.get("safety.stopDistance"));
            case "performance" -> Integer.parseInt(draft.get("performance.warmupResumeMillis"))
                < Integer.parseInt(draft.get("performance.warmupPauseMillis"));
            default -> true;
        };
    }

    private static UUID revision(String module, Map<String, String> values) {
        var text = new StringBuilder(module);
        values.forEach((key, value) -> text.append('|').append(key).append('=').append(value));
        return UUID.nameUUIDFromBytes(text.toString().getBytes(StandardCharsets.UTF_8));
    }

    static State handle(ServerPlayer player, Request request) {
        var module = MODULES.get(request.module());
        if (module == null || !player.hasPermissions(module.permission))
            return ConfigPayload.error(request, Result.DENIED);
        var draft = new TreeMap<String, String>();
        module.fields.forEach((key, value) -> draft.put(key, format(value.get())));
        var version = revision(request.module(), draft);
        var policy = SnapshotPolicy.config(request.changes().isEmpty(), request.revision(), version);
        if (policy != SnapshotPolicy.Menu.PATCH) {
            if (draft.values().stream().anyMatch(value -> value.length() > 128))
                return ConfigPayload.error(request, Result.INVALID);
            Result result = policy == SnapshotPolicy.Menu.FULL ? Result.READY : Result.CONFLICT;
            return new State(request.token(), request.module(), result, version, draft);
        }

        var updates = new ArrayList<Config.Change>();
        var applied = new LinkedHashMap<String, String>();
        try {
            for (var entry : request.changes().entrySet()) {
                String key = entry.getKey();
                var field = module.fields.get(key);
                if (field == null) return ConfigPayload.error(request, Result.INVALID);
                String canonical = stage(field, entry.getValue(), updates);
                if (canonical.length() > 128) return ConfigPayload.error(request, Result.INVALID);
                if (!canonical.equals(draft.put(key, canonical))) {
                    applied.put(key, canonical);
                }
            }
            if (!valid(request.module(), draft)) return ConfigPayload.error(request, Result.INVALID);
        } catch (IllegalArgumentException invalid) {
            return ConfigPayload.error(request, Result.INVALID);
        }
        Config.commit(updates, ConfigHistory.Actor.player(player, "REMOTE_GUI", request.module()));
        return new State(request.token(), request.module(), Result.SAVED, revision(request.module(), draft), applied);
    }

    static State history(ServerPlayer player, Request request) {
        if (!player.hasPermissions(4)) return ConfigPayload.error(request, Result.DENIED);
        return processHistory(request, ConfigHistory.Actor.player(player, "REMOTE_GUI", request.module()));
    }

    public static Result restore(net.minecraft.commands.CommandSourceStack source, String id, UUID revision) {
        if (!source.hasPermission(4) || source.isPlayer() && !Config.remoteAdministration()) return Result.DENIED;
        var actor = source.getEntity() instanceof ServerPlayer player
            ? ConfigHistory.Actor.player(player, "COMMAND", "history")
            : new ConfigHistory.Actor(source.getTextName(), null, 4, "COMMAND", "history");
        if (id.length() != 50) return Result.INVALID;
        var request = new Request(1, "history", revision, Map.of("restore", id));
        var result = processHistory(request, actor).result();
        if (result != Result.SAVED) ConfigHistory.rejected(actor, result.name());
        return result;
    }

    private static State processHistory(Request request, ConfigHistory.Actor actor) {
        UUID revision = ConfigHistory.currentRevision();
        if (request.changes().isEmpty()) {
            var entries = request.module().equals("audit") ? ConfigHistory.audit() : ConfigHistory.list();
            return new State(request.token(), request.module(), Result.READY, revision, entries);
        }
        if (!request.module().equals("history") || !request.changes().keySet().equals(java.util.Set.of("restore")))
            return ConfigPayload.error(request, Result.INVALID);
        if (!revision.equals(request.revision())) return ConfigPayload.error(request, Result.CONFLICT);
        var current = ConfigHistory.capture();
        ConfigHistory.Snapshot backup;
        String id = request.changes().get("restore");
        var updates = new ArrayList<Config.Change>();
        try {
            backup = ConfigHistory.load(id);
            if (!backup.values().keySet().equals(current.values().keySet())) throw new IllegalArgumentException();
            for (var module : MODULES.entrySet()) {
                for (var field : module.getValue().fields.entrySet()) {
                    stage(field.getValue(), backup.values().get(field.getKey()), updates);
                }
                if (!valid(module.getKey(), backup.values())) throw new IllegalArgumentException();
            }
            var generation = backup.generation();
            if (!generation.packs().entrySet().stream().allMatch(e -> TrainGeneration.validPack(e.toString()))
                || !generation.groups().entrySet().stream().allMatch(e -> TrainGeneration.validGroup(e.toString())))
                throw new IllegalArgumentException();
            if (!generation.toString().equals(current.generation().toString()))
                updates.addAll(Config.generationChanges(generation));
        } catch (IllegalArgumentException | com.google.gson.JsonParseException invalid) {
            return ConfigPayload.error(request, Result.INVALID);
        }
        if (!ConfigHistory.currentRevision().equals(revision)) return ConfigPayload.error(request, Result.CONFLICT);
        var operation = new ConfigHistory.Actor(actor.name(), actor.id(), actor.permission(),
            actor.source() + ":RESTORE:" + id, "history");
        if (updates.isEmpty()) ConfigHistory.rejected(operation, "UNCHANGED");
        else Config.commit(updates, operation, backup);
        return new State(request.token(), request.module(), Result.SAVED, ConfigHistory.currentRevision(), Map.of());
    }

    private ServerConfig() {}
}
