package com.xkmxz.skyrail_on_call.server.command;

import com.mojang.logging.LogUtils;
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
        return Commands.literal("debug").requires(source -> source.hasPermission(2))
            .executes(context -> export(context.getSource(), "all")).then(server);
    }

    private static int export(CommandSourceStack source, String module) {
        if (!WRITING.compareAndSet(false, true)) {
            source.sendFailure(Component.translatable("skyrail_on_call.command.debug_busy"));
            return 0;
        }
        var server = source.getServer();
        try {
            String report = DebugReport.capture(server, module);
            CompletableFuture.supplyAsync(() -> DebugFiles.save("server", module, report), Util.ioPool()).whenComplete((file, error) -> {
                WRITING.set(false);
                server.execute(() -> {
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
