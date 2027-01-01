package com.xkmxz.skyrail_on_call.server.command;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.xkmxz.skyrail_on_call.train.template.CapturedTemplates;
import com.xkmxz.skyrail_on_call.train.template.TemplateValidationException;
import com.xkmxz.skyrail_on_call.train.template.TrainTemplates;
import java.io.IOException;
import java.util.List;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;

final class TemplateCommands {
    static LiteralArgumentBuilder<CommandSourceStack> template() {
        return Commands.literal("template").requires(source -> source.hasPermission(2))
            .then(Commands.literal("temporary").then(transferCommand("export", false)).then(transferCommand("append", true)))
            .then(Commands.literal("preview").then(Commands.argument("series", StringArgumentType.string())
                .suggests((context, builder) -> SharedSuggestionProvider.suggest(
                    TrainTemplates.seriesIds().stream().map(StringArgumentType::escapeIfRequired), builder))
                .executes(context -> preview(context.getSource(), StringArgumentType.getString(context, "series")))))
            .then(Commands.literal("import").then(Commands.argument("file", StringArgumentType.string())
                .executes(context -> importBlueprint(context.getSource(), StringArgumentType.getString(context, "file"), null))
                .then(Commands.argument("front", StringArgumentType.word())
                    .suggests((context, builder) -> SharedSuggestionProvider.suggest(
                        List.of("east", "west", "south", "north"), builder))
                    .executes(context -> {
                        Direction front = Direction.byName(StringArgumentType.getString(context, "front"));
                        if (front == null || !front.getAxis().isHorizontal()) {
                            context.getSource().sendFailure(Component.translatable("skyrail_on_call.template.invalid_front"));
                            return 0;
                        }
                        return importBlueprint(context.getSource(), StringArgumentType.getString(context, "file"), front);
                    }))));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> transferCommand(String action, boolean append) {
        String prefix = CapturedTemplates.TEMPORARY_PACK + ":";
        return Commands.literal(action)
            .requires(source -> append || !source.getServer().isDedicatedServer())
            .then(Commands.argument("series", StringArgumentType.word())
            .suggests((context, builder) -> SharedSuggestionProvider.suggest(TrainTemplates.seriesIds().stream()
                .filter(id -> id.startsWith(prefix)).map(id -> id.substring(prefix.length()))
                .filter(id -> !TrainTemplates.DEFAULT_ID.equals(id)), builder))
            .then(Commands.argument("pack", StringArgumentType.word())
                .suggests((context, builder) -> SharedSuggestionProvider.suggest(TrainTemplates.stylePackSources().entrySet()
                    .stream().filter(entry -> append && java.nio.file.Files.isRegularFile(entry.getValue(),
                        java.nio.file.LinkOption.NOFOLLOW_LINKS)).map(java.util.Map.Entry::getKey), builder))
                .executes(context -> transfer(context.getSource(), StringArgumentType.getString(context, "series"),
                    StringArgumentType.getString(context, "pack"), append))));
    }

    private static int transfer(CommandSourceStack source, String id, String pack, boolean append) {
        try {
            String saved = CapturedTemplates.transfer(id, pack, append);
            source.sendSuccess(() -> Component.translatable("skyrail_on_call.capture.transferred", saved), false);
            return 1;
        } catch (java.nio.file.FileAlreadyExistsException error) {
            source.sendFailure(Component.translatable("skyrail_on_call.capture.exists", error.getFile()));
        } catch (TemplateValidationException error) {
            source.sendFailure(error.reason());
        } catch (IOException | RuntimeException error) {
            com.mojang.logging.LogUtils.getLogger().warn("Could not transfer train series {} to {}", id, pack, error);
            source.sendFailure(Component.translatable("skyrail_on_call.capture.save_failed"));
        }
        return 0;
    }

    private static int preview(CommandSourceStack source, String id) {
        var series = TrainTemplates.series(id);
        if (series == null) {
            source.sendFailure(Component.translatable("skyrail_on_call.template.unknown_series", id));
            return 0;
        }
        source.sendSuccess(() -> Component.empty().append(series.label()).append(" (").append(id)
            .append(")\n").append(series.preview()), false);
        return 1;
    }

    private static int importBlueprint(CommandSourceStack source, String file, Direction front) {
        try {
            var preview = TrainTemplates.importBlueprint(file, front);
            source.sendSuccess(() -> Component.translatable("skyrail_on_call.template.imported",
                preview.template().name(), Component.translatable("skyrail_on_call.template.direction." + preview.front().getName()), preview.template().bogeySpacing(),
                preview.dimensions().getX(), preview.dimensions().getY(), preview.dimensions().getZ(), preview.seats()), false);
            return 1;
        } catch (TemplateValidationException error) {
            source.sendFailure(Component.translatable("skyrail_on_call.template.failed", error.reason()));
            return 0;
        } catch (IOException | RuntimeException error) {
            String reason = error.getLocalizedMessage();
            source.sendFailure(Component.translatable("skyrail_on_call.template.failed",
                reason == null ? error.getClass().getSimpleName() : reason));
            return 0;
        }
    }

    private TemplateCommands() {}
}
