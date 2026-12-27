package com.xkmxz.skyrail_on_call.server.train.claim;

import com.simibubi.create.Create;
import com.simibubi.create.content.trains.entity.AddTrainPacket;
import com.simibubi.create.content.trains.entity.Train;
import com.xkmxz.skyrail_on_call.config.Config;
import com.xkmxz.skyrail_on_call.server.train.lifecycle.TemporaryTrains;
import java.util.UUID;
import net.createmod.catnip.platform.CatnipServices;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

public final class TrainClaims {
    public static final int RADIUS = 16;

    public static boolean isOwner(Train train, UUID player) {
        return player.equals(TemporaryTrains.data(train).skyrail$claimant());
    }

    public static long count(UUID player) {
        return Create.RAILWAYS.trains.values().stream().filter(train -> isOwner(train, player)).count();
    }

    public static Item costItem() {
        return BuiltInRegistries.ITEM.get(Config.claimCostItem());
    }

    public static boolean claim(ServerPlayer actor, ServerPlayer owner, Train train, boolean admin) {
        if ((admin && !actor.hasPermissions(2)) || (!admin && actor != owner)
            || !isNearbyTemporary(actor.serverLevel(), actor.position(), train)) {
            return feedback(actor, "unavailable");
        }
        if (count(owner.getUUID()) >= Config.claimLimit()) {
            return feedback(actor, "limit");
        }
        if (!admin) {
            Item item = costItem();
            int cost = Config.claimCostCount();
            if (item == Items.AIR) {
                return feedback(actor, "invalid_cost");
            }
            var items = actor.getInventory().items;
            int available = items.stream().filter(stack -> stack.is(item)).mapToInt(stack -> stack.getCount()).sum();
            if (available < cost) {
                return feedback(actor, "insufficient", cost, item.getDescription());
            }
            for (var stack : items) {
                if (cost == 0) {
                    break;
                }
                if (stack.is(item)) {
                    int used = Math.min(cost, stack.getCount());
                    stack.shrink(used);
                    cost -= used;
                }
            }
            actor.getInventory().setChanged();
        }
        var data = TemporaryTrains.data(train);
        data.skyrail$claimant(owner.getUUID());
        data.skyrail$station(null);
        if (data.skyrail$journey() != null) {
            train.speed = 0;
            train.targetSpeed = 0;
        }
        data.skyrail$journey(null);
        data.skyrail$emptySince(-1);
        train.owner = owner.getUUID();
        Create.RAILWAYS.markTracksDirty();
        CatnipServices.NETWORK.sendToAllClients(new AddTrainPacket(train));
        actor.sendSystemMessage(message("claimed", train.name, owner.getDisplayName()));
        if (actor != owner) {
            owner.sendSystemMessage(message("claimed", train.name, owner.getDisplayName()));
        }
        return true;
    }

    public static boolean isNearbyTemporary(ServerLevel level, Vec3 center, Train train) {
        return train != null && !train.invalid && TemporaryTrains.isTemporary(TemporaryTrains.data(train))
            && train.carriages.stream().anyMatch(carriage -> {
                var position = TemporaryTrains.position(train, carriage, level);
                return position != null && position.distanceToSqr(center) <= RADIUS * RADIUS;
            });
    }

    public static boolean delete(ServerPlayer player, Train train, boolean admin) {
        if (train == null || TemporaryTrains.data(train).skyrail$claimant() == null
            || (admin ? !player.hasPermissions(2) : !isOwner(train, player.getUUID()))) {
            return feedback(player, "unavailable");
        }
        if (TemporaryTrains.hasPassengers(train)) {
            return feedback(player, "occupied");
        }
        TemporaryTrains.remove(train);
        player.sendSystemMessage(message("deleted", train.name));
        return true;
    }

    public static GlobalPos location(ServerPlayer player, Train train) {
        for (var level : player.serverLevel().getServer().getAllLevels()) {
            for (var carriage : train.carriages) {
                var position = TemporaryTrains.position(train, carriage, level);
                if (position != null) {
                    return GlobalPos.of(level.dimension(), BlockPos.containing(position));
                }
            }
        }
        return null;
    }

    public static Component message(String key, Object... args) {
        return Component.translatable("skyrail_on_call.claim." + key, args);
    }

    private static boolean feedback(ServerPlayer player, String key, Object... args) {
        player.sendSystemMessage(message(key, args));
        return false;
    }

    private TrainClaims() {}
}
