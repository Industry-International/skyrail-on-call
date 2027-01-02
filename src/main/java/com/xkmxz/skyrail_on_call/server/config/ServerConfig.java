package com.xkmxz.skyrail_on_call.server.config;

import com.xkmxz.skyrail_on_call.config.Config;
import com.xkmxz.skyrail_on_call.config.ConfigHistory;
import com.xkmxz.skyrail_on_call.server.network.SnapshotPolicy;
import com.xkmxz.skyrail_on_call.server.config.ConfigPayload.Request;
import com.xkmxz.skyrail_on_call.server.config.ConfigPayload.Result;
import com.xkmxz.skyrail_on_call.server.config.ConfigPayload.State;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import static java.util.concurrent.CompletableFuture.completedFuture;
import com.xkmxz.skyrail_on_call.config.TrainGeneration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import net.minecraft.commands.CommandSourceStack;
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
        if (!value.equals(Config.configured(field))) updates.add(Config.change(field, value));
        return format(value);
    }

    private static boolean violatesConstraints(String module, Map<String, String> draft) {
        return switch (module) {
            case "safety" -> Integer.parseInt(draft.get("safety.slowDistance"))
                <= Integer.parseInt(draft.get("safety.stopDistance"));
            case "performance" -> Integer.parseInt(draft.get("performance.warmupResumeMillis"))
                >= Integer.parseInt(draft.get("performance.warmupPauseMillis"));
            default -> false;
        };
    }

    static CompletableFuture<State> handle(ServerPlayer player, Request request) {
        var module = MODULES.get(request.module());
        if (module == null || !player.hasPermissions(module.permission))
            return completedFuture(ConfigPayload.error(request, Result.DENIED));
        var version = Config.version(request.module());
        var draft = new TreeMap<String, String>();
        module.fields.forEach((key, value) -> draft.put(key, format(Config.configured(value))));
        if (!version.equals(Config.version(request.module())))
            return completedFuture(ConfigPayload.error(request, Result.CONFLICT));
        var policy = SnapshotPolicy.config(request.changes().isEmpty(), request.revision(), version.revision());
        if (policy != SnapshotPolicy.Menu.PATCH) {
            if (draft.values().stream().anyMatch(value -> value.length() > 128))
                return completedFuture(ConfigPayload.error(request, Result.INVALID));
            Result result = policy == SnapshotPolicy.Menu.FULL ? Result.READY : Result.CONFLICT;
            return completedFuture(new State(request.token(), request.module(), result, version.revision(), draft));
        }

        var updates = new ArrayList<Config.Change>();
        var applied = new LinkedHashMap<String, String>();
        try {
            for (var entry : request.changes().entrySet()) {
                String key = entry.getKey();
                var field = module.fields.get(key);
                if (field == null) return completedFuture(ConfigPayload.error(request, Result.INVALID));
                String canonical = stage(field, entry.getValue(), updates);
                if (canonical.length() > 128)
                    return completedFuture(ConfigPayload.error(request, Result.INVALID));
                if (!canonical.equals(draft.put(key, canonical))) applied.put(key, canonical);
            }
            if (violatesConstraints(request.module(), draft))
                return completedFuture(ConfigPayload.error(request, Result.INVALID));
        } catch (IllegalArgumentException invalid) {
            return completedFuture(ConfigPayload.error(request, Result.INVALID));
        }
        return Config.commit(updates, ConfigHistory.Actor.player(player, "REMOTE_GUI", request.module()), version,
                permission(player.createCommandSourceStack(), module.permission))
            .thenApply(saved -> new State(request.token(), request.module(), Result.SAVED, saved.revision(), applied));
    }

    static CompletableFuture<State> history(ServerPlayer player, Request request) {
        if (!player.hasPermissions(4)) return completedFuture(ConfigPayload.error(request, Result.DENIED));
        return processHistory(player.createCommandSourceStack(), request,
            ConfigHistory.Actor.player(player, "REMOTE_GUI", request.module()));
    }

    public static CompletableFuture<Result> restore(CommandSourceStack source, String id, UUID revision) {
        if (!source.hasPermission(4) || source.isPlayer() && !Config.remoteAdministration())
            return completedFuture(Result.DENIED);
        if (id.length() != 50) return completedFuture(Result.INVALID);
        var actor = source.getEntity() instanceof ServerPlayer player
            ? ConfigHistory.Actor.player(player, "COMMAND", "history")
            : new ConfigHistory.Actor(source.getTextName(), null, 4, "COMMAND", "history");
        var request = new Request(1, "history", revision, Map.of("restore", id));
        UUID session = ConfigHistory.session();
        return processHistory(source, request, actor).thenApply(state -> {
            if (state.result() != Result.SAVED) ConfigHistory.rejected(session, actor, state.result().name());
            return state.result();
        });
    }

    public static CompletableFuture<Result> importStaged(CommandSourceStack source) {
        if (!source.hasPermission(4) || source.isPlayer() && !Config.remoteAdministration())
            return completedFuture(Result.DENIED);
        var actor = source.getEntity() instanceof ServerPlayer player
            ? ConfigHistory.Actor.player(player, "COMMAND:IMPORT", "all")
            : new ConfigHistory.Actor(source.getTextName(), null, 4, "COMMAND:IMPORT", "all");
        var version = Config.version("all");
        return Config.importStaged(version, actor, ServerConfig::importChanges, permission(source, 4))
            .handle((saved, failure) -> {
                if (failure == null) return Result.SAVED;
                Result result = ConfigPayload.failureResult(failure);
                ConfigHistory.rejected(version.session(), actor, result.name());
                return result;
            });
    }

    private static java.util.List<Config.Change> importChanges(Map<String, Object> staged) {
        var fields = new TreeMap<String, ConfigValue<?>>();
        for (var field : Config.importFields()) fields.put(String.join(".", field.getPath()), field);
        var updates = new ArrayList<Config.Change>();
        var draft = new TreeMap<>(ConfigHistory.capture().values());
        for (var entry : staged.entrySet()) {
            String key = entry.getKey();
            var field = fields.get(key);
            if (field == null) throw new IllegalArgumentException("Unknown import field: " + key);
            Object value = entry.getValue();
            if (key.equals("temporaryTrain.packWeights") || key.equals("temporaryTrain.enabledGroups")) {
                if (!(value instanceof java.util.List<?> list)) throw new IllegalArgumentException(key);
                var ids = new java.util.HashSet<String>();
                for (Object row : list) {
                    boolean valid = key.endsWith(".packWeights") ? TrainGeneration.validPack(row) : TrainGeneration.validGroup(row);
                    if (!valid) throw new IllegalArgumentException(key);
                    String choice = (String) row;
                    if (!ids.add(choice.substring(0, choice.indexOf('=')))) throw new IllegalArgumentException(key);
                }
                if (!list.equals(Config.configured(field))) updates.add(new Config.Change(field, java.util.List.copyOf(list)));
                continue;
            }
            Object sample = field.getDefault();
            if (!(sample.getClass().isInstance(value) || sample instanceof Enum<?> && value instanceof String
                || sample instanceof Double && value instanceof Number)) throw new IllegalArgumentException(key);
            draft.put(key, stage(field, value.toString(), updates));
        }
        for (String module : MODULES.keySet())
            if (violatesConstraints(module, draft)) throw new IllegalArgumentException(module);
        return updates;
    }

    public static BooleanSupplier permission(CommandSourceStack source, int level) {
        var server = source.getServer();
        return () -> {
            var check = new CompletableFuture<Boolean>();
            server.execute(() -> {
                if (source.getEntity() instanceof ServerPlayer player) {
                    check.complete(server.getPlayerList().getPlayer(player.getUUID()) == player
                        && player.hasPermissions(level) && Config.remoteAdministration());
                } else {
                    check.complete(source.hasPermission(level));
                }
            });
            try {
                return check.get(2, java.util.concurrent.TimeUnit.SECONDS);
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
                return false;
            } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException error) {
                return false;
            }
        };
    }

    private static CompletableFuture<State> processHistory(CommandSourceStack source,
                                                          Request request, ConfigHistory.Actor actor) {
        var version = Config.version("all");
        if (request.changes().isEmpty()) {
            return ConfigHistory.submit(version.session(), () -> {
                var entries = request.module().equals("audit") ? ConfigHistory.audit() : ConfigHistory.list();
                return new State(request.token(), request.module(), Result.READY, version.revision(), entries);
            });
        }
        if (!request.module().equals("history") || !request.changes().keySet().equals(java.util.Set.of("restore")))
            return completedFuture(ConfigPayload.error(request, Result.INVALID));
        if (!version.revision().equals(request.revision()))
            return completedFuture(ConfigPayload.error(request, Result.CONFLICT));
        String id = request.changes().get("restore");
        return ConfigHistory.submit(version.session(), () -> ConfigHistory.load(id)).handleAsync((backup, error) -> {
            if (error instanceof IllegalArgumentException || error instanceof com.google.gson.JsonParseException)
                return completedFuture(ConfigPayload.error(request, Result.INVALID));
            if (error != null) return CompletableFuture.<State>failedFuture(error);
            return restoreBackup(source, request, actor, version, backup, id);
        }, source.getServer()).thenCompose(result -> result);
    }

    private static CompletableFuture<State> restoreBackup(CommandSourceStack source,
            Request request, ConfigHistory.Actor actor, Config.Version version, ConfigHistory.Snapshot backup, String id) {
        if (!version.equals(Config.version("all"))) return completedFuture(ConfigPayload.error(request, Result.CONFLICT));
        var current = ConfigHistory.capture();
        var updates = new ArrayList<Config.Change>();
        try {
            if (!backup.values().keySet().equals(current.values().keySet())) throw new IllegalArgumentException();
            for (var module : MODULES.entrySet()) {
                for (var field : module.getValue().fields.entrySet()) {
                    String value = backup.values().get(field.getKey());
                    if (!value.equals(stage(field.getValue(), value, updates))) throw new IllegalArgumentException();
                }
                if (violatesConstraints(module.getKey(), backup.values())) throw new IllegalArgumentException();
            }
            var generation = backup.generation();
            if (!generation.packs().entrySet().stream().allMatch(e -> TrainGeneration.validPack(e.toString()))
                || !generation.groups().entrySet().stream().allMatch(e -> TrainGeneration.validGroup(e.toString())))
                throw new IllegalArgumentException();
            if (!generation.equals(current.generation())) updates.addAll(Config.generationChanges(generation));
        } catch (IllegalArgumentException invalid) {
            return completedFuture(ConfigPayload.error(request, Result.INVALID));
        }
        var operation = new ConfigHistory.Actor(actor.name(), actor.id(), actor.permission(),
            actor.source() + ":RESTORE:" + id, "history");
        return Config.commit(updates, operation, version, permission(source, 4))
            .thenApply(saved -> new State(request.token(), request.module(), Result.SAVED, saved.revision(), Map.of()));
    }

    private ServerConfig() {}
}
