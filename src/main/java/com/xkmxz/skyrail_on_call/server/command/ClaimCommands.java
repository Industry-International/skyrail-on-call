package com.xkmxz.skyrail_on_call.server.command;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.simibubi.create.Create;
import com.xkmxz.skyrail_on_call.server.menu.ClaimMenu;
import com.xkmxz.skyrail_on_call.server.train.claim.TrainClaims;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.commands.arguments.UuidArgument;
import net.minecraft.server.level.ServerPlayer;

final class ClaimCommands {
    static LiteralArgumentBuilder<CommandSourceStack> personal() {
        return Commands.literal("claims")
            .requires(source -> source.getEntity() instanceof ServerPlayer)
            .executes(context -> ClaimMenu.open(context.getSource().getPlayerOrException(), false, ""))
            .then(Commands.argument("search", StringArgumentType.greedyString())
                .executes(context -> ClaimMenu.open(context.getSource().getPlayerOrException(), false,
                    StringArgumentType.getString(context, "search"))));
    }

    static LiteralArgumentBuilder<CommandSourceStack> admin() {
        return Commands.literal("claimadmin")
            .requires(source -> source.hasPermission(2) && source.getEntity() instanceof ServerPlayer)
            .executes(context -> ClaimMenu.open(context.getSource().getPlayerOrException(), true, ""))
            .then(Commands.literal("search").then(Commands.argument("search", StringArgumentType.greedyString())
                .executes(context -> ClaimMenu.open(context.getSource().getPlayerOrException(), true,
                    StringArgumentType.getString(context, "search")))))
            .then(Commands.literal("add").then(Commands.argument("player", EntityArgument.player())
                .then(Commands.argument("train", UuidArgument.uuid()).executes(context ->
                    TrainClaims.claim(context.getSource().getPlayerOrException(),
                        EntityArgument.getPlayer(context, "player"),
                        Create.RAILWAYS.trains.get(UuidArgument.getUuid(context, "train")), true) ? 1 : 0))));
    }

    private ClaimCommands() {}
}
