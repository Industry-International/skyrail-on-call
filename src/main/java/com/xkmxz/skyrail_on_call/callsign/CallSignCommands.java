package com.xkmxz.skyrail_on_call.callsign;

import com.mojang.brigadier.context.CommandContext;
import com.xkmxz.skyrail_on_call.train.TemporaryTrains;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

public final class CallSignCommands {
    static final int MAX_BIND_DISTANCE = 16;

    public static void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("skyrail")
            .requires(source -> source.hasPermission(2))
            .then(Commands.literal("bind")
                .then(Commands.argument("sign", BlockPosArgument.blockPos())
                    .then(Commands.argument("track", BlockPosArgument.blockPos())
                        .executes(CallSignCommands::bind)))));
    }

    private static int bind(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        ServerLevel level = source.getLevel();
        BlockPos signPos = BlockPosArgument.getBlockPos(context, "sign");
        BlockPos track = BlockPosArgument.getBlockPos(context, "track");
        if (!level.hasChunkAt(signPos) || !(level.getBlockEntity(signPos) instanceof CallSignEntity sign)) {
            source.sendFailure(Component.translatable("skyrail_on_call.no_sign"));
            return 0;
        }
        if (TemporaryTrains.hasTrain(level, signPos)) {
            source.sendFailure(Component.translatable("skyrail_on_call.already_called"));
            return 0;
        }
        if (signPos.distSqr(track) > MAX_BIND_DISTANCE * MAX_BIND_DISTANCE
            || !TemporaryTrains.canPlaceOnTrack(level, track)) {
            source.sendFailure(Component.translatable("skyrail_on_call.invalid_track"));
            return 0;
        }
        sign.bind(track);
        source.sendSuccess(() -> Component.translatable("skyrail_on_call.bound", track.toShortString()), true);
        return 1;
    }
}
