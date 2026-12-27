package com.xkmxz.skyrail_on_call.server.train.lifecycle;

import com.mojang.logging.LogUtils;
import com.simibubi.create.Create;
import com.simibubi.create.content.trains.entity.AddTrainPacket;
import com.simibubi.create.content.trains.entity.CarriageContraptionEntity;
import com.simibubi.create.content.trains.entity.RemoveTrainPacket;
import com.simibubi.create.content.trains.entity.Train;
import com.simibubi.create.content.trains.track.ITrackBlock;
import com.xkmxz.skyrail_on_call.config.Config;
import com.xkmxz.skyrail_on_call.config.TrainNames;
import com.xkmxz.skyrail_on_call.mixin.create.CarriageAccess;
import com.xkmxz.skyrail_on_call.server.train.journey.CallJourney;
import com.xkmxz.skyrail_on_call.train.state.JourneyState;
import com.xkmxz.skyrail_on_call.train.state.TemporaryTrain;
import com.xkmxz.skyrail_on_call.train.template.TrainTemplate;
import com.xkmxz.skyrail_on_call.train.template.TrainTemplates;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import net.createmod.catnip.platform.CatnipServices;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.slf4j.Logger;

public final class TemporaryTrains {
    public static final int MAX_SPAWN_RADIUS = 16;
    private static final Logger LOGGER = LogUtils.getLogger();

    public record LocatedTrain(Train train, BlockPos pos, double distanceSquared) {
    }

    public static Train find(ServerLevel level, BlockPos signPos) {
        GlobalPos station = GlobalPos.of(level.dimension(), signPos);
        for (Train train : Create.RAILWAYS.trains.values()) {
            if (isTemporary(data(train)) && station.equals(data(train).skyrail$station())) {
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
        TrainTemplate template = TrainTemplates.selected();
        if (template == null) {
            return "invalid_template";
        }
        if (track != null) {
            return dispatch(level, caller, signPos, track, template);
        }
        String failure = "no_platform_track";
        for (BlockPos candidate : nearbyTracks(level, Vec3.atCenterOf(signPos), 8)) {
            String result = dispatch(level, caller, signPos, candidate, template);
            if ("approaching".equals(result) || "spawn_failed".equals(result)) {
                return result;
            }
            if (!"invalid_track".equals(result)) {
                failure = result;
            }
        }
        return failure;
    }

    private static String dispatch(ServerLevel level, ServerPlayer caller, BlockPos signPos, BlockPos track,
                                   TrainTemplate template) {
        TrainPlacement stop = TrainPlacement.resolve(level, track, template);
        if (stop == null) {
            return "invalid_track";
        }
        if (!hasClearSpace(level, stop)) {
            return "obstructed";
        }
        long now = level.getServer().overworld().getGameTime();
        GlobalPos station = GlobalPos.of(level.dimension(), signPos);
        for (int distance = 48; distance >= 24; distance -= 4) {
            for (int direction : new int[] {1, -1}) {
                BlockPos start = track.relative(stop.forward(), -direction * distance);
                TrainPlacement placement = TrainPlacement.resolve(level, start, template);
                if (placement == null || !CallJourney.connects(level, placement, stop, direction * distance)) {
                    continue;
                }
                var journey = new JourneyState(track, stop.forward(), direction, now);
                String result = spawn(level, caller, station, start, placement, journey);
                if ("called".equals(result)) {
                    return "approaching";
                }
                if ("spawn_failed".equals(result)) {
                    return result;
                }
            }
        }
        return "no_approach";
    }

    private static List<BlockPos> nearbyTracks(ServerLevel level, Vec3 center, int radius) {
        BlockPos min = BlockPos.containing(center.subtract(radius, radius, radius));
        BlockPos max = BlockPos.containing(center.add(radius, radius, radius));
        List<BlockPos> tracks = new ArrayList<>();
        for (BlockPos pos : BlockPos.betweenClosed(min, max)) {
            if (Vec3.atCenterOf(pos).distanceToSqr(center) <= (double) radius * radius
                && level.hasChunkAt(pos) && level.getBlockState(pos).getBlock() instanceof ITrackBlock) {
                tracks.add(pos.immutable());
            }
        }
        tracks.sort(Comparator.comparingDouble(pos -> Vec3.atCenterOf(pos).distanceToSqr(center)));
        return tracks;
    }

    public static String spawnNearest(ServerPlayer player, int radius) {
        ServerLevel level = player.serverLevel();
        List<BlockPos> tracks = nearbyTracks(level, player.position(), radius);
        if (tracks.isEmpty()) {
            return "command.no_track";
        }
        TrainTemplate template = TrainTemplates.selected();
        if (template == null) {
            return "invalid_template";
        }
        boolean obstructed = false;
        for (BlockPos track : tracks) {
            TrainPlacement placement = TrainPlacement.resolve(level, track, template);
            String result = placement == null ? "invalid_track" : spawn(level, player, null, track, placement, null);
            switch (result) {
                case "invalid_track" -> { }
                case "obstructed" -> obstructed = true;
                default -> {
                    return result;
                }
            }
        }
        return obstructed ? "obstructed" : "command.no_track";
    }

    private static boolean hasClearSpace(ServerLevel level, TrainPlacement placement) {
        var space = placement.space();
        return level.hasChunksAt(BlockPos.containing(space.minX, space.minY, space.minZ),
                BlockPos.containing(space.maxX - 0.001, space.maxY, space.maxZ - 0.001))
            && level.getWorldBorder().isWithinBounds(space) && level.noCollision(space)
            && level.getEntities((net.minecraft.world.entity.Entity) null, space, entity -> !entity.isSpectator()).isEmpty();
    }

    private static String spawn(ServerLevel level, ServerPlayer caller, GlobalPos station, BlockPos track,
                                TrainPlacement placement, JourneyState journey) {
        if (!hasClearSpace(level, placement)) {
            return "obstructed";
        }

        TrainTemplate template = placement.template();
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
            train.name = TrainNames.randomName();
            if (station == null) {
                data(train).skyrail$markCommandSpawned();
            } else {
                data(train).skyrail$station(station);
                data(train).skyrail$journey(journey);
            }
            data(train).skyrail$emptySince(journey == null ? level.getServer().overworld().getGameTime() : -1);
            carriage.setContraption(level, TemplateContraptions.create(template, level, placement.forward()));
            train.collectInitiallyOccupiedSignalBlocks();
            Create.RAILWAYS.addTrain(train);
            Create.RAILWAYS.markTracksDirty();
            CatnipServices.NETWORK.sendToAllClients(new AddTrainPacket(train));
            return "called";
        } catch (RuntimeException error) {
            if (Create.RAILWAYS.trains.get(train.id) == train) {
                remove(train);
            }
            LOGGER.error("Could not spawn train on track {}", track, error);
            return "spawn_failed";
        }
    }

    public static List<LocatedTrain> locate(ServerLevel level, Vec3 center, int radius) {
        List<LocatedTrain> matches = new ArrayList<>();
        double maxDistanceSquared = (double) radius * radius;
        for (Train train : Create.RAILWAYS.trains.values()) {
            if (!isTemporary(data(train)) || train.invalid) {
                continue;
            }
            LocatedTrain nearest = null;
            for (var carriage : train.carriages) {
                Vec3 position = position(train, carriage, level);
                if (position == null) {
                    continue;
                }
                double distanceSquared = position.distanceToSqr(center);
                if (distanceSquared <= maxDistanceSquared && (nearest == null
                    || distanceSquared < nearest.distanceSquared())) {
                    nearest = new LocatedTrain(train, BlockPos.containing(position), distanceSquared);
                }
            }
            if (nearest != null) {
                matches.add(nearest);
            }
        }
        matches.sort(Comparator.comparingDouble(LocatedTrain::distanceSquared));
        return matches;
    }

    public static Vec3 position(Train train, com.simibubi.create.content.trains.entity.Carriage carriage, ServerLevel level) {
        var dimensional = carriage.getDimensionalIfPresent(level.dimension());
        if (dimensional != null && dimensional.positionAnchor != null) {
            return dimensional.positionAnchor;
        }
        var point = carriage.getLeadingPoint();
        if (train.graph == null || point.edge == null || point.node1 == null
            || !level.dimension().equals(point.node1.getLocation().getDimension()) || point.edge.isInterDimensional()) {
            return null;
        }
        return point.getPosition(train.graph);
    }

    public static int clear(ServerLevel level, Vec3 center, int radius) {
        List<LocatedTrain> matches = locate(level, center, radius);
        for (LocatedTrain match : matches) {
            remove(match.train());
        }
        return matches.size();
    }

    public static boolean isTemporary(TemporaryTrain train) {
        return train.skyrail$claimant() == null && (train.skyrail$station() != null || train.skyrail$commandSpawned());
    }

    public static void tick(ServerTickEvent.Post event) {
        long now = event.getServer().overworld().getGameTime();
        long emptyTimeoutTicks = Config.emptyTimeoutTicks();
        List<Train> expired = new ArrayList<>();
        for (Train train : Create.RAILWAYS.trains.values()) {
            TemporaryTrain data = data(train);
            if (!isTemporary(data) || train.invalid) {
                continue;
            }
            boolean occupied = hasPassengers(train);
            JourneyState journey = data.skyrail$journey();
            if (journey != null) {
                if (CallJourney.tick(event.getServer(), train, data, journey, occupied, now, emptyTimeoutTicks)) {
                    expired.add(train);
                }
                continue;
            }
            long since = data.skyrail$emptySince();
            if (occupied) {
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

    public static Train playerTrain(net.minecraft.server.level.ServerPlayer player) {
        if (player.getVehicle() instanceof CarriageContraptionEntity entity && entity.getCarriage() != null) {
            return entity.getCarriage().train;
        }
        return null;
    }

    public static boolean hasPassengers(Train train) {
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

    public static void remove(Train train) {
        train.leaveStation();
        Create.RAILWAYS.removeTrain(train.id);
        for (var carriage : train.carriages) {
            carriage.forEachPresentEntity(CarriageContraptionEntity::discard);
        }
        Create.RAILWAYS.markTracksDirty();
        CatnipServices.NETWORK.sendToAllClients(new RemoveTrainPacket(train));
    }

    public static TemporaryTrain data(Train train) {
        return (TemporaryTrain) train;
    }
}
