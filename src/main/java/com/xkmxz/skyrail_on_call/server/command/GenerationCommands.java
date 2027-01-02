package com.xkmxz.skyrail_on_call.server.command;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.xkmxz.skyrail_on_call.server.config.ConfigPayload;
import com.xkmxz.skyrail_on_call.server.config.ServerConfig;
import com.xkmxz.skyrail_on_call.config.Config;
import com.xkmxz.skyrail_on_call.config.ConfigHistory;
import com.xkmxz.skyrail_on_call.config.TrainGeneration;
import com.xkmxz.skyrail_on_call.server.train.network.GenerationPayload;
import com.xkmxz.skyrail_on_call.train.template.TrainTemplates;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.network.chat.Component;

final class GenerationCommands {
    private static final int PAGE_SIZE = 8;
    private enum Action { SHOW, ON, OFF, WEIGHT, DIRECT }

    static LiteralArgumentBuilder<CommandSourceStack> generation() {
        return Commands.literal("generation")
            .requires(source -> !source.isPlayer() || Config.remoteAdministration())
            .executes(context -> GenerationPayload.open(context.getSource().getPlayerOrException()))
            .then(Commands.literal("list")
                .executes(context -> list(context.getSource(), 1))
                .then(Commands.argument("page", IntegerArgumentType.integer(1))
                    .executes(context -> list(context.getSource(), IntegerArgumentType.getInteger(context, "page")))))
            .then(target(true))
            .then(target(false));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> target(boolean pack) {
        var id = Commands.argument("id", StringArgumentType.string())
            .suggests((context, builder) -> {
                var ids = TrainTemplates.seriesIds().stream();
                if (pack) ids = ids.map(TrainGeneration::packOf).distinct();
                String prefix = builder.getRemainingLowerCase();
                ids.map(StringArgumentType::escapeIfRequired)
                    .filter(key -> key.startsWith(prefix) || key.startsWith("\"" + prefix))
                    .limit(50).forEach(builder::suggest);
                return builder.buildFuture();
            })
            .executes(context -> run(context, pack, Action.SHOW))
            .then(Commands.literal("on").executes(context -> run(context, pack, Action.ON)))
            .then(Commands.literal("off").executes(context -> run(context, pack, Action.OFF)))
            .then(Commands.literal("weight")
                .then(Commands.argument("value", IntegerArgumentType.integer(1, TrainGeneration.MAX_WEIGHT))
                    .executes(context -> run(context, pack, Action.WEIGHT))));
        if (pack) id.then(Commands.literal("direct").executes(context -> run(context, true, Action.DIRECT)));
        return Commands.literal(pack ? "pack" : "group").then(id);
    }

    private static int list(CommandSourceStack source, int page) {
        var available = TrainTemplates.choices();
        var ids = new ArrayList<>(available.keySet());
        ids.addAll(TrainTemplates.unavailableSeries());
        int pages = Math.max(1, Math.ceilDiv(ids.size(), PAGE_SIZE));
        if (page > pages) {
            source.sendFailure(text("invalid_page", pages));
            return 0;
        }
        var settings = Config.generation();
        var message = text("page", page, pages, ids.size()).copy();
        int start = (page - 1) * PAGE_SIZE;
        for (String id : ids.subList(start, Math.min(ids.size(), start + PAGE_SIZE))) {
            message.append("\n").append(available.containsKey(id) ? groupStatus(id, settings.groups()) : text("missing", id));
        }
        source.sendSuccess(() -> message, false);
        return 1;
    }

    private static int run(CommandContext<CommandSourceStack> context, boolean pack, Action action) {
        var source = context.getSource();
        String id = StringArgumentType.getString(context, "id");
        List<String> members;
        if (pack) {
            members = TrainTemplates.seriesIds().stream().filter(key -> TrainGeneration.packOf(key).equals(id)).toList();
        } else if (TrainTemplates.validSelection(id) && !TrainTemplates.DEFAULT_ID.equals(id)
            && TrainTemplates.selection(id) != null) {
            members = List.of(id);
        } else {
            members = List.of();
        }
        if (members.isEmpty()) {
            source.sendFailure(text("unknown", id));
            return 0;
        }

        var version = Config.version("generation");
        var current = Config.configuredGeneration();
        var packs = new LinkedHashMap<>(current.packs());
        var groups = new LinkedHashMap<>(current.groups());
        switch (action) {
            case ON, OFF -> {
                for (String key : members) {
                    int weight = Math.abs(groups.getOrDefault(key, 1));
                    groups.put(key, action == Action.ON ? weight : -weight);
                }
            }
            case WEIGHT -> {
                int value = IntegerArgumentType.getInteger(context, "value");
                if (pack) packs.put(id, value);
                else groups.put(id, groups.getOrDefault(id, -1) > 0 ? value : -value);
            }
            case DIRECT -> packs.remove(id);
            case SHOW -> { }
        }
        var updated = new TrainGeneration(packs, groups);
        if (!updated.equals(current)) {
            var actor = source.getEntity() instanceof ServerPlayer player
                ? ConfigHistory.Actor.player(player, "COMMAND", "generation")
                : new ConfigHistory.Actor(source.getTextName(), null, 4, "COMMAND", "generation");
            Config.commit(Config.generationChanges(updated), actor, version,
                ServerConfig.permission(source, 2))
                .whenCompleteAsync((saved, failure) -> {
                    if (!ConfigHistory.active(version.session())) return;
                    if (failure != null) {
                        String status = switch (ConfigPayload.failureResult(failure)) {
                            case CONFLICT -> "remote_conflict";
                            case DENIED -> "history.denied";
                            case BUSY -> "admin.busy";
                            case ROLLBACK_FAILED -> "admin.rollback";
                            default -> "save_failed";
                        };
                        source.sendFailure(Component.translatable("skyrail_on_call.config_screen." + status));
                    } else {
                        report(source, id, pack, members, packs, groups);
                    }
                }, source.getServer());
        } else {
            report(source, id, pack, members, packs, groups);
        }
        return 1;
    }

    private static void report(CommandSourceStack source, String id, boolean pack, List<String> members,
                               Map<String, Integer> packs, Map<String, Integer> groups) {
        if (pack) {
            long enabled = members.stream().filter(key -> groups.getOrDefault(key, 0) > 0).count();
            Component mode = packs.containsKey(id) ? text("weight", packs.get(id)) : text("direct");
            source.sendSuccess(() -> text("pack", id, enabled, members.size(), mode), false);
        } else {
            source.sendSuccess(() -> groupStatus(id, groups), false);
        }
    }

    private static Component groupStatus(String id, Map<String, Integer> groups) {
        int weight = groups.getOrDefault(id, -1);
        return text(weight > 0 ? "on" : "off", StringArgumentType.escapeIfRequired(id), Math.abs(weight));
    }

    private static Component text(String key, Object... args) {
        return Component.translatable("skyrail_on_call.command.generation." + key, args);
    }

    private GenerationCommands() {}
}
