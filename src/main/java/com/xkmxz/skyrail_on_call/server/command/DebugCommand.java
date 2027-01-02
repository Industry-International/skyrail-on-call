package com.xkmxz.skyrail_on_call.server.command;

import com.mojang.logging.LogUtils;
import com.xkmxz.skyrail_on_call.config.CacheDirectories;
import com.xkmxz.skyrail_on_call.server.train.runtime.DebugReport;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minecraft.Util;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;

final class DebugCommand {
    private static final AtomicBoolean WRITING = new AtomicBoolean();
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss-SSS");

    static int export(CommandSourceStack source) {
        if (!WRITING.compareAndSet(false, true)) {
            source.sendFailure(Component.translatable("skyrail_on_call.command.debug_busy"));
            return 0;
        }
        var server = source.getServer();
        try {
            String report = DebugReport.capture(server);
            CompletableFuture.supplyAsync(() -> save(report), Util.ioPool()).whenComplete((file, error) -> {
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

    private static Path save(String report) {
        try {
            Path directory = Files.createDirectories(CacheDirectories.debug());
            Path temp = Files.createTempFile(directory, "skyrail-" + DATE.format(LocalDateTime.now()) + "-", ".tmp");
            try {
                Files.writeString(temp, report);
                return Files.move(temp, temp.resolveSibling(temp.getFileName().toString().replace(".tmp", ".log")));
            } finally {
                Files.deleteIfExists(temp);
            }
        } catch (IOException error) {
            throw new java.io.UncheckedIOException(error);
        }
    }

    private static void failed(CommandSourceStack source, Throwable error) {
        LogUtils.getLogger().error("Could not export Skyrail debug log", error);
        source.sendFailure(Component.translatable("skyrail_on_call.command.debug_failed", error.getClass().getSimpleName()));
    }
}
