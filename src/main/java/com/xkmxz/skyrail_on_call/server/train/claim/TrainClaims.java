package com.xkmxz.skyrail_on_call.server.train.claim;

import com.simibubi.create.Create;
import com.simibubi.create.content.trains.entity.AddTrainPacket;
import com.simibubi.create.content.trains.entity.Train;
import com.xkmxz.skyrail_on_call.config.Config;
import com.xkmxz.skyrail_on_call.server.train.lifecycle.TemporaryTrains;
import com.xkmxz.skyrail_on_call.server.train.motion.MotionResolver;
import com.xkmxz.skyrail_on_call.server.train.navigation.NavigationTrips;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainIdentity;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainRuntime;
import com.xkmxz.skyrail_on_call.train.state.ClaimCost;
import com.xkmxz.skyrail_on_call.train.template.BlueprintClaimCosts;
import com.xkmxz.skyrail_on_call.train.template.TrainTemplates;
import java.util.UUID;
import javax.annotation.Nullable;
import net.createmod.catnip.platform.CatnipServices;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

public final class TrainClaims {
    public static final int RADIUS = 16;

    public static boolean isOwner(Train train, UUID player) {
        return player.equals(TemporaryTrains.data(train).skyrail$claimant());
    }

    public static long count(UUID player) {
        return TrainRuntime.index().claimedCount(player);
    }

    public static ClaimCost costFor(@Nullable Train train) {
        if (train == null) return ClaimCost.configuredDefault();
        String id = TemporaryTrains.data(train).skyrail$templateId();
        if (id.contains(":")) {
            var series = TrainTemplates.series(id);
            return series == null ? ClaimCost.configuredDefault() : series.effectiveClaimCost();
        }
        var cost = BlueprintClaimCosts.find(id);
        return cost == null ? ClaimCost.configuredDefault() : cost;
    }

    public static boolean assign(ServerPlayer actor, ServerPlayer owner, Train train) {
        return actor.hasPermissions(2) ? claim(actor, owner, train, null, null) : feedback(actor, "unavailable");
    }

    public static boolean payAndClaim(ServerPlayer player, Train train, SimpleContainer payment, ClaimCost quotedCost) {
        return claim(player, player, train, payment, quotedCost);
    }

    private static boolean claim(ServerPlayer actor, ServerPlayer owner, Train train, @Nullable SimpleContainer payment,
                                 @Nullable ClaimCost quotedCost) {
        if (!isNearbyTemporary(actor.serverLevel(), actor.position(), train)
            || NavigationTrips.collecting(train)) {
            return feedback(actor, "unavailable");
        }
        if (count(owner.getUUID()) >= Config.claimLimit()) {
            return feedback(actor, "limit");
        }
        if (payment != null) {
            ClaimCost actualCost = costFor(train);
            if (!actualCost.equals(quotedCost)) {
                return feedback(actor, "price_changed");
            }
            var item = actualCost.item();
            int cost = actualCost.count();
            if (item == Items.AIR) {
                return feedback(actor, "invalid_cost");
            }
            if (payment.countItem(item) < cost) {
                return feedback(actor, "insufficient", cost, item.getDescription());
            }
            for (int slot = 0; cost > 0 && slot < payment.getContainerSize(); slot++) {
                if (payment.getItem(slot).is(item)) {
                    cost -= payment.removeItem(slot, cost).getCount();
                }
            }
        }
        var data = TemporaryTrains.data(train);
        data.skyrail$claimant(owner.getUUID());
        data.skyrail$station(null);
        if (data.skyrail$journey() != null) {
            MotionResolver.stop(train);
        }
        data.skyrail$journey(null);
        data.skyrail$emptySince(-1);
        train.owner = owner.getUUID();
        Create.RAILWAYS.markTracksDirty();
        CatnipServices.NETWORK.sendToAllClients(new AddTrainPacket(train));
        TrainRuntime.broadcast("claim", train);
        actor.sendSystemMessage(message("claimed", train.name, owner.getDisplayName()));
        if (actor != owner) {
            owner.sendSystemMessage(message("claimed", train.name, owner.getDisplayName()));
        }
        return true;
    }

    public static boolean isNearbyTemporary(ServerLevel level, Vec3 center, Train train) {
        return train != null && !train.invalid && TrainIdentity.of(train) == TrainIdentity.TEMPORARY
            && train.carriages.stream().anyMatch(carriage -> {
                var position = TemporaryTrains.position(train, carriage, level);
                return position != null && position.distanceToSqr(center) <= RADIUS * RADIUS;
            });
    }

    public static boolean delete(ServerPlayer player, Train train, boolean admin) {
        if (!canManage(player, train, admin)) {
            return feedback(player, "unavailable");
        }
        return deleteEmpty(player, train);
    }

    public static boolean deleteNearby(ServerPlayer player, Train train) {
        if (!player.hasPermissions(2) || !isNearbyTemporary(player.serverLevel(), player.position(), train)) {
            return feedback(player, "unavailable");
        }
        return deleteEmpty(player, train);
    }

    private static boolean deleteEmpty(ServerPlayer player, Train train) {
        if (TemporaryTrains.hasPassengers(train)) {
            return feedback(player, "occupied");
        }
        NavigationTrips.interruptTemporary(train);
        TemporaryTrains.remove(train);
        player.sendSystemMessage(message("deleted", train.name));
        return true;
    }

    public static boolean release(ServerPlayer player, Train train, boolean admin) {
        if (!canManage(player, train, admin)) {
            return feedback(player, "unavailable");
        }
        var data = TemporaryTrains.data(train);
        data.skyrail$claimant(null);
        data.skyrail$markCommandSpawned();
        train.owner = null;
        data.skyrail$emptySince(TemporaryTrains.hasPassengers(train) ? -1
            : player.server.overworld().getGameTime());
        Create.RAILWAYS.markTracksDirty();
        CatnipServices.NETWORK.sendToAllClients(new AddTrainPacket(train));
        TrainRuntime.broadcast("release", train);
        player.sendSystemMessage(message("released", train.name));
        return true;
    }

    @SuppressWarnings("BooleanMethodIsAlwaysInverted")
    private static boolean canManage(ServerPlayer player, Train train, boolean admin) {
        return train != null && TrainIdentity.of(train) == TrainIdentity.CLAIMED
            && (admin ? player.hasPermissions(2) : isOwner(train, player.getUUID()));
    }

    public static GlobalPos location(ServerPlayer player, Train train) {
        for (var level : player.server.getAllLevels()) {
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
