package com.xkmxz.skyrail_on_call.server.command;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.tree.CommandNode;
import com.xkmxz.skyrail_on_call.block.CallSigns;
import com.xkmxz.skyrail_on_call.block.entity.CallSignEntity;
import com.xkmxz.skyrail_on_call.server.callsign.CallSignActions;
import com.xkmxz.skyrail_on_call.server.callsign.CallStopNames;
import com.xkmxz.skyrail_on_call.server.train.lifecycle.TemporaryTrains;
import com.xkmxz.skyrail_on_call.train.template.TrainSeries;
import com.xkmxz.skyrail_on_call.train.template.TrainTemplates;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

public final class CallSignCommands {
    private static final int DEFAULT_QUERY_RADIUS = 64;
    private static final int MAX_QUERY_RADIUS = 256;

    public static void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("skyrail")
            .executes(CallSignCommands::help)
            .then(Commands.literal("help").executes(CallSignCommands::help))
            .then(ClaimCommands.personal())
            .then(ClaimCommands.admin())
            .then(TemplateCommands.template())
            .then(Commands.literal("bind")
                .requires(source -> source.hasPermission(2))
                .then(Commands.argument("sign", BlockPosArgument.blockPos())
                    .then(Commands.argument("track", BlockPosArgument.blockPos())
                        .executes(CallSignCommands::bind))))
            .then(Commands.literal("stationname")
                .requires(source -> source.hasPermission(2))
                .then(Commands.argument("sign", BlockPosArgument.blockPos())
                    .then(Commands.argument("name", StringArgumentType.greedyString())
                        .executes(CallSignCommands::renameStation))))
            .then(Commands.literal("clear")
                .requires(source -> source.hasPermission(2))
                .then(Commands.argument("radius", IntegerArgumentType.integer(1))
                    .executes(context -> clear(context.getSource(), IntegerArgumentType.getInteger(context, "radius")))))
            .then(Commands.literal("spawn")
                .requires(source -> source.hasPermission(2))
                .executes(context -> spawn(context.getSource(), TemporaryTrains.MAX_SPAWN_RADIUS))
                .then(Commands.argument("radius", IntegerArgumentType.integer(1, TemporaryTrains.MAX_SPAWN_RADIUS))
                    .executes(context -> spawn(context.getSource(), IntegerArgumentType.getInteger(context, "radius"))))
                .then(Commands.literal("pack").then(Commands.argument("pack", StringArgumentType.word())
                    .suggests((context, builder) -> SharedSuggestionProvider.suggest(TrainTemplates.seriesIds().stream()
                        .map(id -> id.substring(0, id.indexOf(':'))).distinct(), builder))
                    .executes(context -> spawnFromPack(context.getSource(), StringArgumentType.getString(context, "pack")))
                    .then(Commands.argument("series", StringArgumentType.word())
                        .suggests((context, builder) -> {
                            String pack = StringArgumentType.getString(context, "pack");
                            return SharedSuggestionProvider.suggest(seriesInPack(pack).stream()
                                .map(id -> id.substring(pack.length() + 1)), builder);
                        })
                        .executes(context -> spawnSeries(context.getSource(), StringArgumentType.getString(context, "pack")
                            + ":" + StringArgumentType.getString(context, "series")))))))
            .then(Commands.literal("query")
                .requires(source -> source.hasPermission(2))
                .then(Commands.literal("train")
                    .executes(context -> queryTrains(context.getSource(), DEFAULT_QUERY_RADIUS))
                    .then(Commands.argument("radius", IntegerArgumentType.integer(1, MAX_QUERY_RADIUS))
                        .executes(context -> queryTrains(context.getSource(), IntegerArgumentType.getInteger(context, "radius")))))
                .then(Commands.literal("sign")
                    .executes(context -> querySigns(context.getSource(), DEFAULT_QUERY_RADIUS))
                    .then(Commands.argument("radius", IntegerArgumentType.integer(1, MAX_QUERY_RADIUS))
                        .executes(context -> querySigns(context.getSource(), IntegerArgumentType.getInteger(context, "radius")))))));
    }

    private static int help(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        CommandNode<CommandSourceStack> skyrail = source.getServer().getCommands().getDispatcher()
            .getRoot().getChild("skyrail");
        source.sendSuccess(() -> Component.translatable("skyrail_on_call.command.help.title"), false);
        sendHelp(source, "help", "/skyrail help");
        if (skyrail.getChild("claims").canUse(source)) {
            sendHelp(source, "claims", "/skyrail claims [search]");
        }
        if (skyrail.getChild("claimadmin").canUse(source)) {
            sendHelp(source, "claimadmin", "/skyrail claimadmin [search <query>]");
            sendHelp(source, "claimadmin_add", "/skyrail claimadmin add <player> <train UUID>");
        }
        if (skyrail.getChild("spawn").canUse(source) && source.getEntity() instanceof ServerPlayer) {
            sendHelp(source, "spawn", "/skyrail spawn [radius]", TemporaryTrains.MAX_SPAWN_RADIUS);
            sendHelp(source, "spawn_pack", "/skyrail spawn pack <pack_id> [series_id]", TemporaryTrains.MAX_SPAWN_RADIUS);
        }
        if (skyrail.getChild("clear").canUse(source)) {
            sendHelp(source, "clear", "/skyrail clear <radius>");
        }
        if (skyrail.getChild("query").canUse(source)) {
            sendHelp(source, "query_train", "/skyrail query train [radius]", DEFAULT_QUERY_RADIUS, MAX_QUERY_RADIUS);
            sendHelp(source, "query_sign", "/skyrail query sign [radius]", DEFAULT_QUERY_RADIUS, MAX_QUERY_RADIUS);
        }
        if (skyrail.getChild("bind").canUse(source)) {
            sendHelp(source, "bind", "/skyrail bind <sign x y z> <track x y z>");
            sendHelp(source, "stationname", "/skyrail stationname <sign x y z> <name>");
        }
        if (skyrail.getChild("template").canUse(source)) {
            sendHelp(source, "template", "/skyrail template import <file> [east|west|south|north]");
            sendHelp(source, "template", "/skyrail template preview \"<pack_id>:<series_id>\"");
        }
        return 1;
    }

    private static void sendHelp(CommandSourceStack source, String key, String usage, Object... details) {
        Component description = Component.translatable("skyrail_on_call.command.help." + key, details);
        source.sendSuccess(() -> Component.literal(usage).withStyle(ChatFormatting.AQUA)
            .append(Component.literal(" · ").withStyle(ChatFormatting.GRAY))
            .append(description.copy().withStyle(ChatFormatting.GRAY)), false);
    }

    private static int bind(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        ServerLevel level = source.getLevel();
        BlockPos signPos = BlockPosArgument.getBlockPos(context, "sign");
        BlockPos track = BlockPosArgument.getBlockPos(context, "track");
        if (!level.hasChunk(SectionPos.blockToSectionCoord(signPos.getX()), SectionPos.blockToSectionCoord(signPos.getZ())) || !(level.getBlockEntity(signPos) instanceof CallSignEntity sign)) {
            source.sendFailure(Component.translatable("skyrail_on_call.no_sign"));
            return 0;
        }
        if (TemporaryTrains.hasTrain(level, signPos)) {
            source.sendFailure(Component.translatable("skyrail_on_call.already_called"));
            return 0;
        }
        if (signPos.distSqr(track) > CallSignActions.MAX_BIND_DISTANCE * CallSignActions.MAX_BIND_DISTANCE
            || !TemporaryTrains.isCallStop(level, track)) {
            source.sendFailure(Component.translatable("skyrail_on_call.invalid_track"));
            return 0;
        }
        sign.bind(track);
        source.sendSuccess(() -> Component.translatable("skyrail_on_call.bound", track.toShortString()), true);
        return 1;
    }

    private static int spawn(CommandSourceStack source, int radius) throws CommandSyntaxException {
        return queueSpawn(source, source.getPlayerOrException(), radius, TrainTemplates::selected,
            Component.translatable("skyrail_on_call.command.spawned"));
    }

    private static List<String> seriesInPack(String pack) {
        String prefix = pack + ":";
        return TrainTemplates.seriesIds().stream().filter(id -> id.startsWith(prefix)).toList();
    }

    private static int spawnFromPack(CommandSourceStack source, String pack) throws CommandSyntaxException {
        List<String> ids = seriesInPack(pack);
        if (ids.isEmpty()) {
            source.sendFailure(Component.translatable("skyrail_on_call.command.spawn_unknown_pack", pack));
            return 0;
        }
        return spawnSeries(source, ids.get(ThreadLocalRandom.current().nextInt(ids.size())));
    }

    private static int spawnSeries(CommandSourceStack source, String id) throws CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        TrainSeries series = TrainTemplates.series(id);
        if (series == null) {
            var missing = TrainTemplates.requiredMods(id).stream().filter(mod -> !mod.installed())
                .map(mod -> mod.name() + " (" + mod.id() + ")").toList();
            source.sendFailure(missing.isEmpty()
                ? Component.translatable("skyrail_on_call.template.unknown_series", id)
                : Component.translatable("skyrail_on_call.template.missing_required_mods", String.join(", ", missing)));
            return 0;
        }
        return queueSpawn(source, player, TemporaryTrains.MAX_SPAWN_RADIUS, () -> series,
            Component.translatable("skyrail_on_call.command.spawned_series", series.label(), id));
    }

    private static int queueSpawn(CommandSourceStack source, ServerPlayer player, int radius,
                                  java.util.function.Supplier<TrainSeries> series, Component success) {
        String result = TemporaryTrains.spawnNearest(player, radius, series, status -> {
            if ("called".equals(status)) {
                source.sendSuccess(() -> success, true);
            } else {
                source.sendFailure(Component.translatable("skyrail_on_call." + status));
            }
        });
        if ("preparing_spawn".equals(result)) {
            source.sendSuccess(() -> Component.translatable("skyrail_on_call.preparing_spawn"), false);
            return 1;
        }
        source.sendFailure(Component.translatable("skyrail_on_call." + result));
        return 0;
    }

    private static int renameStation(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        CommandSourceStack source = context.getSource();
        ServerLevel level = source.getLevel();
        BlockPos pos = BlockPosArgument.getLoadedBlockPos(context, "sign");
        if (!(level.getBlockEntity(pos) instanceof CallSignEntity sign)) {
            source.sendFailure(Component.translatable("skyrail_on_call.no_sign"));
            return 0;
        }
        BlockPos track = sign.track();
        if (track == null) {
            source.sendFailure(Component.translatable("skyrail_on_call.command.stationname_unbound"));
            return 0;
        }
        String name = StringArgumentType.getString(context, "name").strip();
        if (!TrainTemplates.validStationName(name)) {
            source.sendFailure(Component.translatable("skyrail_on_call.command.stationname_invalid"));
            return 0;
        }
        CallStopNames.rename(level, track, name);
        source.sendSuccess(() -> Component.translatable("skyrail_on_call.command.stationname_saved", name), true);
        return 1;
    }

    private static int clear(CommandSourceStack source, int radius) {
        int cleared = TemporaryTrains.clear(source.getLevel(), source.getPosition(), radius);
        source.sendSuccess(() -> Component.translatable("skyrail_on_call.command.cleared", cleared, radius), true);
        return cleared;
    }

    private static int queryTrains(CommandSourceStack source, int radius) {
        var trains = TemporaryTrains.locate(source.getLevel(), source.getPosition(), radius);
        if (trains.isEmpty()) {
            source.sendFailure(Component.translatable("skyrail_on_call.command.no_trains", radius));
            return 0;
        }
        for (var match : trains) {
            sendLocation(source, match.train().name, match.pos());
        }
        return trains.size();
    }

    private static int querySigns(CommandSourceStack source, int radius) {
        ServerLevel level = source.getLevel();
        Vec3 center = source.getPosition();
        BlockPos min = BlockPos.containing(center.subtract(radius, radius, radius));
        BlockPos max = BlockPos.containing(center.add(radius, radius, radius));
        List<BlockPos> signs = new ArrayList<>();
        for (int x = SectionPos.blockToSectionCoord(min.getX()); x <= SectionPos.blockToSectionCoord(max.getX()); x++) {
            for (int z = SectionPos.blockToSectionCoord(min.getZ()); z <= SectionPos.blockToSectionCoord(max.getZ()); z++) {
                var chunk = level.getChunkSource().getChunkNow(x, z);
                if (chunk == null) {
                    continue;
                }
                for (BlockPos pos : chunk.getBlockEntitiesPos()) {
                    if (Vec3.atCenterOf(pos).distanceToSqr(center) <= (double) radius * radius
                        && chunk.getBlockState(pos).is(CallSigns.CALL_SIGN.get())) {
                        signs.add(pos);
                    }
                }
            }
        }
        if (signs.isEmpty()) {
            source.sendFailure(Component.translatable("skyrail_on_call.command.no_signs", radius));
            return 0;
        }
        signs.sort(Comparator.comparingDouble(pos -> Vec3.atCenterOf(pos).distanceToSqr(center)));
        for (BlockPos pos : signs) {
            sendLocation(source, CallSigns.CALL_SIGN.get().getName(), pos);
        }
        return signs.size();
    }

    private static void sendLocation(CommandSourceStack source, Component name, BlockPos pos) {
        String dimension = source.getLevel().dimension().location().toString();
        String tp = "/execute in " + dimension + " run tp @s " + pos.getX() + " " + (pos.getY() + 1)
            + " " + pos.getZ();
        Component button = Component.translatable("skyrail_on_call.command.teleport")
            .withStyle(style -> style.withColor(ChatFormatting.AQUA).withUnderlined(true)
                .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, tp))
                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal(tp))));
        source.sendSuccess(() -> Component.translatable("skyrail_on_call.command.location",
            name, pos.toShortString(), dimension, button), false);
    }
}
