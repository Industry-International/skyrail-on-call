package com.xkmxz.skyrail_on_call.client.network;

import com.mojang.logging.LogUtils;
import com.xkmxz.skyrail_on_call.client.screen.ClientCaches;
import com.xkmxz.skyrail_on_call.Skyrail_on_call;
import com.xkmxz.skyrail_on_call.config.DebugFiles;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;

@EventBusSubscriber(modid = Skyrail_on_call.ID, value = Dist.CLIENT)
public final class ClientDebug {
    private record Event(String module, String line) {}
    private final ArrayDeque<Event> events = new ArrayDeque<>();
    private boolean writing;

    public void record(String module, String detail) {
        if (events.size() == 2048) events.removeFirst();
        events.addLast(new Event(module, Instant.now() + " [" + module + "] " + detail));
    }

    @SubscribeEvent
    public static void register(RegisterClientCommandsEvent event) {
        var client = Commands.literal("client").executes(context -> export("all"));
        for (var module : List.of("all", "gui", "network", "map", "cache")) {
            client.then(Commands.literal(module).executes(context -> export(module)));
        }
        event.getDispatcher().register(Commands.literal("skyrail").then(Commands.literal("debug").then(client)));
    }

    private static int export(String module) {
        var session = ClientSession.current();
        var minecraft = Minecraft.getInstance();
        if (session == null || minecraft.player == null) return 0;
        var history = session.debug;
        if (history.writing) {
            minecraft.player.sendSystemMessage(Component.translatable("skyrail_on_call.command.client_debug_busy"));
            return 0;
        }
        var report = new StringBuilder("Skyrail On Call client module=").append(module)
            .append(" player=").append(minecraft.player.getUUID()).append(" time=").append(Instant.now())
            .append(" fps=").append(minecraft.getFps()).append(" Java=").append(Runtime.version()).append('\n');
        if (module.equals("all") || module.equals("cache")) {
            var caches = ClientCaches.current();
            report.append("pending=").append(caches.queued()).append('\n');
            caches.snapshot().forEach((name, stats) -> report.append(name).append(' ').append(stats).append('\n'));
        }
        for (var event : history.events) {
            if (module.equals("all") || module.equals(event.module)) report.append(event.line).append('\n');
        }
        String text = report.append("=== END ===\n").toString();
        history.writing = true;
        CompletableFuture.supplyAsync(() -> DebugFiles.save("client", module, text), Util.ioPool())
            .whenCompleteAsync((file, error) -> {
                history.writing = false;
                if (error != null) LogUtils.getLogger().error("Could not export Skyrail client log", error);
                if (!session.active() || minecraft.player == null) return;
                minecraft.player.sendSystemMessage(error == null
                    ? Component.translatable("skyrail_on_call.command.client_debug_saved",
                        "skyrail-navigation-cache/debug/" + file.getFileName())
                    : Component.translatable("skyrail_on_call.command.client_debug_failed",
                        error.getCause() == null ? error.getClass().getSimpleName() : error.getCause().getClass().getSimpleName()));
            }, minecraft);
        return 1;
    }
}
