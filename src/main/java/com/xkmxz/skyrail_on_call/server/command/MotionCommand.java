package com.xkmxz.skyrail_on_call.server.command;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.simibubi.create.Create;
import com.xkmxz.skyrail_on_call.server.train.motion.ConstraintSource;
import com.xkmxz.skyrail_on_call.server.train.motion.MotionConstraints.Direction;
import com.xkmxz.skyrail_on_call.server.train.motion.MotionSource;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainRuntime;
import java.util.Locale;
import java.util.UUID;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.UuidArgument;
import net.minecraft.network.chat.Component;

final class MotionCommand {
    private MotionCommand() {}

    static LiteralArgumentBuilder<CommandSourceStack> query() {
        return Commands.literal("motion")
            .then(Commands.argument("train", UuidArgument.uuid())
                .suggests((context, builder) -> SharedSuggestionProvider.suggest(
                    Create.RAILWAYS.trains.keySet().stream().map(UUID::toString), builder))
                .executes(context -> show(context.getSource(), UuidArgument.getUuid(context, "train"))));
    }

    private static int show(CommandSourceStack source, UUID id) {
        var train = Create.RAILWAYS.trains.get(id);
        if (train == null) {
            source.sendFailure(text("missing", id.toString()));
            return 0;
        }
        var report = TrainRuntime.components().motion.report(train);
        if (report == null) {
            source.sendSuccess(() -> text("empty", train.name, id.toString(), number(train.speed)), false);
            return 1;
        }
        source.sendSuccess(() -> text("header", train.name, id.toString(), driver(report.owner())), false);
        source.sendSuccess(() -> text("speed", number(report.requested()), number(report.speed()),
            number(report.requestedTarget()), number(report.target())), false);
        source.sendSuccess(() -> direction("forward", report.forward()), false);
        source.sendSuccess(() -> direction("reverse", report.reverse()), false);
        source.sendSuccess(() -> text("participants", sources(report.participants())), false);
        if (report.wheelSources() != 0)
            source.sendSuccess(() -> text("wheel", number(report.wheelRequest()), number(report.wheelResult()),
                sources(report.wheelSources())), false);
        if (report.rejected() != null)
            source.sendSuccess(() -> text("rejected", driver(report.rejected()), driver(report.blocker())), false);
        return 1;
    }

    private static Component direction(String key, Direction limit) {
        var reason = switch (limit.reason()) {
            case NONE -> limit.speed() == 0 ? sources(limit.speedSources()) : text("none");
            case DOCK_FAILED -> Component.translatable("skyrail_on_call.station.dock_failed");
            default -> Component.translatable("skyrail_on_call.cruise." + limit.reason().name().toLowerCase(Locale.ROOT));
        };
        return text(key, number(limit.speed()), sources(limit.speedSources()),
            number(limit.travel()), sources(limit.travelSources()), reason);
    }

    private static Component driver(MotionSource owner) {
        return text("driver." + owner.name().toLowerCase(Locale.ROOT));
    }

    private static Component sources(int mask) {
        if (mask == 0) return text("none");
        var list = Component.empty();
        boolean first = true;
        for (var source : ConstraintSource.values()) {
            if ((mask & source.bit()) == 0) continue;
            if (!first) list.append(" + ");
            list.append(text("source." + source.name().toLowerCase(Locale.ROOT)));
            first = false;
        }
        return list;
    }

    private static String number(double value) {
        if (Double.isNaN(value)) return "—";
        return Double.isInfinite(value) ? "∞" : String.format(Locale.ROOT, "%.4f", value);
    }

    private static Component text(String key, Object... args) {
        return Component.translatable("skyrail_on_call.command.motion." + key, args);
    }
}
