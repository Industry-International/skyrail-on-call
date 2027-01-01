package com.xkmxz.skyrail_on_call.server.train.lifecycle;

import com.simibubi.create.Create;
import com.simibubi.create.content.trains.entity.CarriageContraptionEntity;
import com.simibubi.create.content.trains.entity.Train;
import com.xkmxz.skyrail_on_call.block.entity.CallSignEntity;
import com.xkmxz.skyrail_on_call.server.train.navigation.NavigationTrips;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainRuntime;
import com.xkmxz.skyrail_on_call.train.state.JourneyState;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** 一次叫车牌删除预览。确认时重新定位，客户端只能回传本次预览编号。 */
public record SignTrainRemoval(UUID token, UUID trainId, Component name, double distance,
                               CallSignEntity sign, BlockPos track, long expiresAt) {
    private static final int RANGE = 16;
    private static final double EPSILON = 1e-6;

    public record Check(SignTrainRemoval preview, String error) {
        private static Check failed(String reason) {
            return new Check(null, reason);
        }
    }

    public static Check inspect(ServerPlayer player, CallSignEntity sign, GlobalPos origin) {
        //noinspection resource
        ServerLevel level = player.serverLevel();
        Vec3 center = origin.pos().getCenter();
        Train nearest = null;
        double best = RANGE * RANGE;
        boolean tied = false;
        // 先查附近已加载的车体，再按车厢局部坐标计算到方块外表面的距离。
        var area = new AABB(origin.pos()).inflate(RANGE);
        for (var entity : level.getEntitiesOfClass(CarriageContraptionEntity.class, area)) {
            var carriage = entity.getCarriage();
            if (carriage == null || carriage.train == null || entity.getContraption() == null
                || entity.getContraption().getBlocks().isEmpty()) return Check.failed("delete_unknown");
            Train train = carriage.train;
            if (carriage.presentInMultipleDimensions()) return Check.failed("delete_unknown");
            double distance = distanceSquared(entity, center);
            if (!Double.isFinite(distance)) return Check.failed("delete_unknown");
            if (distance > RANGE * RANGE) continue;
            if (nearest == null || distance < best - EPSILON) {
                nearest = train;
                best = distance;
                tied = false;
            } else if (train != nearest && Math.abs(distance - best) <= EPSILON) {
                tied = true;
            }
        }
        if (nearest == null) return Check.failed("delete_none");
        if (tied) return Check.failed("delete_tie");
        if (nearest.invalid || Create.RAILWAYS.trains.get(nearest.id) != nearest) return Check.failed("delete_unknown");
        var data = TemporaryTrains.data(nearest);
        if (!TemporaryTrains.isTemporary(data)) return Check.failed("delete_protected");
        if (data.skyrail$station() != null && !origin.equals(data.skyrail$station())) return Check.failed("delete_station");
        if (TemporaryTrains.hasPassengers(nearest)) return Check.failed("delete_occupied");
        var journey = data.skyrail$journey();
        if (journey != null && journey.phase() == JourneyState.Phase.WAITING
            && !player.getUUID().equals(nearest.owner)) return Check.failed("delete_waiting");
        if (TrainRuntime.lifecycle().calls.hasTickets(nearest) || !NavigationTrips.canRemoveAtSign(nearest))
            return Check.failed("delete_busy");
        var preview = new SignTrainRemoval(UUID.randomUUID(), nearest.id, nearest.name.copy(), Math.sqrt(best),
            sign, sign.track(), level.getGameTime() + 20 * 15);
        return new Check(preview, null);
    }

    private static double distanceSquared(CarriageContraptionEntity entity, Vec3 center) {
        Vec3 point = entity.toLocalVector(center, 1, false);
        double best = Double.POSITIVE_INFINITY;
        for (BlockPos pos : entity.getContraption().getBlocks().keySet()) {
            double dx = Math.max(0, Math.abs(point.x - pos.getX() - 0.5) - 0.5);
            double dy = Math.max(0, Math.abs(point.y - pos.getY() - 0.5) - 0.5);
            double dz = Math.max(0, Math.abs(point.z - pos.getZ() - 0.5) - 0.5);
            best = Math.min(best, dx * dx + dy * dy + dz * dz);
            if (best == 0) break;
        }
        return best;
    }

    // 仅在有效确认即将提交时兜底，防止区块边界外的长车厢或未实体化列车被空间查询漏掉。
    private boolean hasUncertainNeighbor(ServerLevel level, Vec3 center) {
        double limit = distance * distance + EPSILON;
        for (var train : Create.RAILWAYS.trains.values()) {
            if (train.invalid || train.id.equals(trainId)) continue;
            for (var carriage : train.carriages) {
                var dimension = carriage.getDimensionalIfPresent(level.dimension());
                var entity = dimension == null || dimension.entity == null ? null : dimension.entity.get();
                if (entity != null && entity.isAlive()) {
                    if (entity.getBoundingBox().distanceToSqr(center) > limit) continue;
                    if (entity.getContraption() == null || entity.getContraption().getBlocks().isEmpty()
                        || distanceSquared(entity, center) <= limit) return true;
                    continue;
                }
                var anchor = TemporaryTrains.position(train, carriage, level);
                if (anchor != null && anchor.distanceToSqr(center) <= RANGE * RANGE) return true;
            }
        }
        return false;
    }

    public String confirm(ServerPlayer player, CallSignEntity current, GlobalPos origin) {
        //noinspection resource
        if (current != sign || !Objects.equals(track, current.track())
            || player.serverLevel().getGameTime() >= expiresAt) return "delete_changed";
        var check = inspect(player, current, origin);
        if (check.error != null) return check.error;
        var next = check.preview;
        if (!trainId.equals(next.trainId) || !name.equals(next.name)
            || Math.abs(distance - next.distance) > EPSILON) return "delete_changed";
        if (hasUncertainNeighbor(player.serverLevel(), origin.pos().getCenter())) return "delete_unknown";
        TemporaryTrains.remove(Create.RAILWAYS.trains.get(trainId));
        return "deleted";
    }
}
