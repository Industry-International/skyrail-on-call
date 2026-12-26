package com.xkmxz.skyrail_on_call.train;

import com.mojang.logging.LogUtils;
import com.simibubi.create.Create;
import com.simibubi.create.content.trains.entity.AddTrainPacket;
import com.simibubi.create.content.trains.entity.CarriageContraptionEntity;
import com.simibubi.create.content.trains.entity.RemoveTrainPacket;
import com.simibubi.create.content.trains.entity.Train;
import com.xkmxz.skyrail_on_call.config.Config;
import com.xkmxz.skyrail_on_call.mixin.CarriageAccess;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.createmod.catnip.platform.CatnipServices;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.slf4j.Logger;

public final class TemporaryTrains {
    private static final Logger LOGGER = LogUtils.getLogger();

    static Train find(ServerLevel level, BlockPos signPos) {
        GlobalPos station = GlobalPos.of(level.dimension(), signPos);
        for (Train train : Create.RAILWAYS.trains.values()) {
            if (station.equals(data(train).skyrail$station())) {
                return train;
            }
        }
        return null;
    }

    public static boolean hasTrain(ServerLevel level, BlockPos signPos) {
        return find(level, signPos) != null;
    }

    public static boolean canPlaceOnTrack(ServerLevel level, BlockPos track) {
        return TrainPlacement.resolve(level, track) != null;
    }

    public static String call(ServerLevel level, ServerPlayer caller, BlockPos signPos, BlockPos track) {
        if (find(level, signPos) != null) {
            return "already_called";
        }
        if (track == null) {
            return "unbound";
        }
        TrainTemplate template = TrainTemplates.selected();
        TrainPlacement placement = TrainPlacement.resolve(level, track, template);
        if (placement == null) {
            return "invalid_track";
        }
        var space = placement.space();
        if (!level.hasChunksAt(BlockPos.containing(space.minX, space.minY, space.minZ),
                BlockPos.containing(space.maxX - 0.001, space.maxY, space.maxZ - 0.001))
            || !level.getWorldBorder().isWithinBounds(space) || !level.noCollision(space)
            || !level.getEntities((net.minecraft.world.entity.Entity) null, space, entity -> !entity.isSpectator()).isEmpty()) {
            return "obstructed";
        }

        var carriage = placement.carriage();
        var train = new Train(UUID.randomUUID(), caller.getUUID(), placement.graph(), List.of(carriage),
            List.of(), true, 0);
        if (carriage.isOnIncompatibleTrack()) {
            return "invalid_track";
        }
        Vec3 start = Vec3.atBottomCenterOf(track.relative(placement.forward(), template.maxTrackOffset()));
        Vec3 end = Vec3.atBottomCenterOf(track.relative(placement.forward(), template.minTrackOffset()));
        if (train.findCollidingTrain(level, start, end, level.dimension()) != null) {
            return "obstructed";
        }

        try {
            train.name = Component.translatable("skyrail_on_call.train");
            data(train).skyrail$station(GlobalPos.of(level.dimension(), signPos));
            data(train).skyrail$emptySince(level.getServer().overworld().getGameTime());
            carriage.setContraption(level, template.contraption(level, placement.forward()));
            train.collectInitiallyOccupiedSignalBlocks();
            Create.RAILWAYS.addTrain(train);
            Create.RAILWAYS.markTracksDirty();
            CatnipServices.NETWORK.sendToAllClients(new AddTrainPacket(train));
            return "called";
        } catch (RuntimeException error) {
            if (Create.RAILWAYS.trains.get(train.id) == train) {
                remove(train);
            }
            LOGGER.error("叫车牌 {} 生成列车失败", signPos, error);
            return "spawn_failed";
        }
    }

    public static void tick(ServerTickEvent.Post event) {
        long now = event.getServer().overworld().getGameTime();
        long emptyTimeoutTicks = Config.emptyTimeoutTicks();
        List<Train> expired = new ArrayList<>();
        for (Train train : Create.RAILWAYS.trains.values()) {
            TemporaryTrain data = data(train);
            if (data.skyrail$station() == null || train.invalid) {
                continue;
            }
            long since = data.skyrail$emptySince();
            if (hasPassengers(train)) {
                if (since >= 0) {
                    data.skyrail$emptySince(-1);
                    Create.RAILWAYS.markTracksDirty();
                }
            } else if (since < 0 || since > now) {
                data.skyrail$emptySince(now);
                Create.RAILWAYS.markTracksDirty();
            } else if (now - since >= emptyTimeoutTicks) {
                expired.add(train);
            }
        }
        for (Train train : expired) {
            if (!hasPassengers(train)) {
                remove(train);
            }
        }
    }

    private static boolean hasPassengers(Train train) {
        for (var carriage : train.carriages) {
            if (!((CarriageAccess) carriage).skyrail$storedPassengers().isEmpty()) {
                return true;
            }
            boolean[] occupied = {false};
            carriage.forEachPresentEntity(entity -> occupied[0] |= !entity.getPassengers().isEmpty());
            if (occupied[0]) {
                return true;
            }
        }
        return false;
    }

    private static void remove(Train train) {
        train.leaveStation();
        Create.RAILWAYS.removeTrain(train.id);
        for (var carriage : train.carriages) {
            carriage.forEachPresentEntity(CarriageContraptionEntity::discard);
        }
        Create.RAILWAYS.markTracksDirty();
        CatnipServices.NETWORK.sendToAllClients(new RemoveTrainPacket(train));
    }

    private static TemporaryTrain data(Train train) {
        return (TemporaryTrain) train;
    }
}
