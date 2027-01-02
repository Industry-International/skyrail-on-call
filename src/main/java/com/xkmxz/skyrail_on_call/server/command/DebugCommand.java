package com.xkmxz.skyrail_on_call.server.command;

import com.mojang.logging.LogUtils;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.xkmxz.skyrail_on_call.config.Config;
import com.xkmxz.skyrail_on_call.config.ConfigHistory;
import com.xkmxz.skyrail_on_call.server.config.ConfigPayload;
import com.xkmxz.skyrail_on_call.server.config.ServerConfig;
import com.xkmxz.skyrail_on_call.server.config.ConfigPayload.Result;
import net.minecraft.commands.arguments.UuidArgument;
import com.xkmxz.skyrail_on_call.config.DebugFiles;
import com.xkmxz.skyrail_on_call.server.train.runtime.DebugReport;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.minecraft.commands.Commands;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minecraft.Util;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;

final class DebugCommand {
    private static final AtomicBoolean WRITING = new AtomicBoolean();

    static LiteralArgumentBuilder<CommandSourceStack> tree() {
        var server = Commands.literal("server").executes(context -> export(context.getSource(), "all"));
        for (String module : DebugReport.MODULES) {
            server.then(Commands.literal(module).executes(context -> export(context.getSource(), module)));
        }
        server.then(Commands.literal("audit").requires(DebugCommand::admin)
            .executes(context -> export(context.getSource(), "audit")));
        server.then(Commands.literal("history").requires(DebugCommand::admin)
            .executes(context -> export(context.getSource(), "history")));
        server.then(Commands.literal("import-config").requires(DebugCommand::admin)
            .executes(context -> finishConfig(context.getSource(), ServerConfig.importStaged(context.getSource()), "import")));
        server.then(Commands.literal("rollback").requires(DebugCommand::admin)
            .then(Commands.argument("backup", StringArgumentType.word())
                .then(Commands.argument("revision", UuidArgument.uuid())
                    .executes(context -> rollback(context.getSource(), StringArgumentType.getString(context, "backup"),
                        UuidArgument.getUuid(context, "revision"))))));
        return Commands.literal("debug").requires(source -> source.hasPermission(2))
            .executes(context -> export(context.getSource(), "all")).then(server);
    }

    private static boolean admin(CommandSourceStack source) {
        return source.hasPermission(4) && (!source.isPlayer() || Config.remoteAdministration());
    }

    private static int rollback(CommandSourceStack source, String backup, java.util.UUID version) {
        if (!admin(source)) return 0;
        return finishConfig(source, ServerConfig.restore(source, backup, version), "history");
    }

    private static int finishConfig(CommandSourceStack source, CompletableFuture<Result> operation, String section) {
        var session = ConfigHistory.session();
        operation.whenCompleteAsync((result, error) -> {
            if (!ConfigHistory.active(session)) return;
            Result outcome = error == null ? result : ConfigPayload.failureResult(error);
            if (outcome == Result.SAVED) {
                source.sendSuccess(() -> Component.translatable("skyrail_on_call.config_screen." + section + ".saved"), true);
                return;
            }
            source.sendFailure(Component.translatable("skyrail_on_call.config_screen." + switch (outcome) {
                case CONFLICT -> "remote_conflict";
                case DENIED -> "history.denied";
                case BUSY -> "admin.busy";
                case FAILED -> section + ".failed";
                case ROLLBACK_FAILED -> "admin.rollback";
                default -> section + ".invalid";
            }));
        }, source.getServer());
        return 1;
    }

    private static int export(CommandSourceStack source, String module) {
        if (!WRITING.compareAndSet(false, true)) {
            source.sendFailure(Component.translatable("skyrail_on_call.command.debug_busy"));
            return 0;
        }
        var server = source.getServer();
        try {
            boolean history = module.equals("history") || module.equals("audit");
            var session = ConfigHistory.session();
            String report = DebugReport.capture(server, module);
            var writing = history
                ? ConfigHistory.submit(session, () -> DebugFiles.save("server", module,
                    report + ConfigHistory.debugText(module), session))
                : CompletableFuture.supplyAsync(() -> DebugFiles.save("server", module, report), Util.ioPool());
            writing.whenComplete((file, error) -> {
                WRITING.set(false);
                server.execute(() -> {
                    if (history && !ConfigHistory.active(session)) return;
                    if (error != null) {
                        failed(source, error.getCause() == null ? error : error.getCause());
                    } else {
                        source.sendSuccess(() -> Component.translatable("skyrail_on_call.command.debug_saved",
                            "skyrail-navigation-cache/debug/" + file.getFileName()), false);
                    }
                });
            });
            return 1;
        } catch (RuntimeException error) {
            WRITING.set(false);
            failed(source, error);
            return 0;
        }
    }

    private static void failed(CommandSourceStack source, Throwable error) {
        LogUtils.getLogger().error("Could not export Skyrail debug log", error);
        source.sendFailure(Component.translatable("skyrail_on_call.command.debug_failed", error.getClass().getSimpleName()));
    }
}
