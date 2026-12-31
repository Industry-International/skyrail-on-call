package com.xkmxz.skyrail_on_call.server.train.lifecycle;

import static com.xkmxz.skyrail_on_call.server.train.lifecycle.LoadedChunks.hasLoadedChunk;

import com.mojang.logging.LogUtils;
import com.simibubi.create.AllBlocks;
import com.simibubi.create.Create;
import com.xkmxz.skyrail_on_call.server.callsign.NavigationStations.Station;
import com.simibubi.create.content.contraptions.actors.trainControls.ControlsBlock;
import com.simibubi.create.content.trains.entity.AddTrainPacket;
import com.simibubi.create.content.trains.entity.Carriage;
import com.simibubi.create.content.trains.entity.CarriageContraptionEntity;
import com.simibubi.create.content.trains.entity.RemoveTrainPacket;
import com.simibubi.create.content.trains.entity.Train;
import com.simibubi.create.content.trains.entity.TravellingPoint;
import com.simibubi.create.content.trains.graph.TrackGraph;
import com.simibubi.create.content.trains.track.ITrackBlock;
import com.xkmxz.skyrail_on_call.config.Config;
import com.xkmxz.skyrail_on_call.config.TrainNames;
import com.xkmxz.skyrail_on_call.mixin.create.CarriageAccess;
import com.xkmxz.skyrail_on_call.server.train.journey.CallJourney;
import com.xkmxz.skyrail_on_call.train.state.JourneyState;
import com.xkmxz.skyrail_on_call.train.state.TemporaryTrain;
import com.xkmxz.skyrail_on_call.train.state.StationOccupancy;
import com.xkmxz.skyrail_on_call.server.train.journey.RailTraffic;
import com.xkmxz.skyrail_on_call.server.train.journey.SignalControl;
import com.xkmxz.skyrail_on_call.train.template.TrainSeries;
import com.xkmxz.skyrail_on_call.train.template.TrainTemplate;
import com.xkmxz.skyrail_on_call.train.template.TrainTemplates;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.createmod.catnip.platform.CatnipServices;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import com.xkmxz.skyrail_on_call.server.train.journey.NavigationTrips;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import org.slf4j.Logger;

public final class TemporaryTrains {
    public static final int MAX_SPAWN_RADIUS = 16;
    private static final int CALL_STOP_SEARCH_RADIUS = 8;
    private static final Logger LOGGER = LogUtils.getLogger();

    public record LocatedTrain(Train train, BlockPos pos, double distanceSquared) {
    }

    public static Train find(ServerLevel level, BlockPos signPos) {
        GlobalPos station = GlobalPos.of(level.dimension(), signPos);
        for (Train train : Create.RAILWAYS.trains.values()) {
            var data = data(train);
            if (isTemporary(data) && station.equals(data.skyrail$station())
                && (data.skyrail$occupancy() == null || !data.skyrail$occupancy().released())) {
                return train;
            }
        }
        return null;
    }

    public static void bindCall(Train train, UUID caller, GlobalPos station, StationOccupancy occupancy) {
        var data = data(train);
        train.owner = caller;
        data.skyrail$station(station);
        data.skyrail$occupancy(occupancy);
        data.skyrail$journey(null);
        data.skyrail$emptySince(-1);
        Create.RAILWAYS.markTracksDirty();
        CatnipServices.NETWORK.sendToAllClients(new AddTrainPacket(train));
    }

    public static boolean hasTrain(ServerLevel level, BlockPos signPos) {
        return find(level, signPos) != null || pending(GlobalPos.of(level.dimension(), signPos));
    }

    public static boolean pending(GlobalPos station) {
        return CallDispatch.pending(station);
    }

    public static boolean isCallStop(ServerLevel level, BlockPos track) {
        return TrainPlacement.trackAnchor(level, track) != null;
    }

    public record NavigationCall(NavigationTrips.Plan plan, List<TrainTemplate> formation,
                                 TrainSeries series, int arrivalSide, long[] previewGeometry, Station reuseTarget) {}

    public static boolean accepted(String result) {
        return "approaching".equals(result) || "called".equals(result)
            || "preparing_call".equals(result) || "call_queued".equals(result);
    }

    public static int queuePosition(GlobalPos station, UUID caller) {
        return CallDispatch.position(station, caller);
    }

    public static boolean navigationPending(GlobalPos station, UUID caller) {
        return CallDispatch.pending(station, caller);
    }

    public static void cancelNavigationCall(GlobalPos station, UUID caller) {
        CallDispatch.cancel(station, caller);
    }

    public static String callNavigation(ServerPlayer player, GlobalPos station, BlockPos track, NavigationCall call) {
        return CallDispatch.queue(player.serverLevel(), player, station, track, call.formation(), call.series(),
            call.arrivalSide(), call.reuseTarget());
    }

    public static NavigationCall previewStationCall(ServerPlayer player, Station source, Station target) {
        if (target == null) return null;
        var track = source.track();
        var level = player.serverLevel();
        var anchor = TrainPlacement.stopAnchor(level, source.sign(), track);
        if (anchor == null) return null;
        var match = NavigationTrips.nearestIdle(level, source.sign(), track, anchor, target);
        if (match != null) {
            var plan = match.onward();
            return new NavigationCall(plan, List.of(), null, 0, plan.geometry(), target);
        }
        var spawn = previewNavigation(player, source.sign(), track, target);
        return spawn == null ? null : new NavigationCall(spawn.plan(), spawn.formation(), spawn.series(),
            spawn.arrivalSide(), spawn.previewGeometry(), target);
    }

    public static NavigationCall previewNavigation(ServerPlayer player, GlobalPos sign, BlockPos track, Station target) {
        if (target == null) return null;
        ServerLevel level = player.serverLevel();
        var anchor = TrainPlacement.stopAnchor(level, sign, track);
        var series = TrainTemplates.selected();
        if (anchor == null || series == null) return null;
        var formation = series.sample();
        var layout = TrainPlacement.layout(level, formation);
        var point = anchor.point();
        for (int direction : new int[]{1, -1}) {
            if (!anchor.allows(direction)) continue;
            var start = direction > 0 ? TrainPlacement.copy(point) : TrainPlacement.reverse(anchor.graph(), point);
            if (anchor.platform() != null && start != null
                && !CallJourney.followTrack(anchor.graph(), start, -formation.getFirst().leading().halfSpacing())) continue;
            if (start == null) continue;
            var placement = TrainPlacement.resolve(level, anchor.graph(), start, formation, layout);
            if (placement == null) continue;
            var train = probe(player, placement);
            var rear = formation.getLast();
            var controls = AllBlocks.TRAIN_CONTROLS.get();
            var settings = new StructurePlaceSettings();
            boolean rearCab = rear.structure().filterBlocks(BlockPos.ZERO, settings, controls).stream()
                .anyMatch(block -> rear.rotation().rotate(block.state().getValue(ControlsBlock.FACING)) == Direction.WEST);
            var plan = NavigationTrips.plan(player.getServer(), train, target.target(), target.sign(), rearCab);
            if (plan == null) continue;
            var geometry = plan.geometry();
            if (geometry.length > 0) {
                boolean backwards = plan.path().distance < 0;
                var wheel = backwards ? train.carriages.getLast().getTrailingPoint()
                    : train.carriages.getFirst().getLeadingPoint();
                var boarding = placement.boardingGeometry(start, wheel, backwards);
                geometry = java.util.Arrays.copyOf(boarding, boarding.length + geometry.length);
                System.arraycopy(plan.geometry(), 0, geometry, boarding.length, plan.geometry().length);
            }
            return new NavigationCall(plan, formation, series, direction, geometry, null);
        }
        return null;
    }

    public record CallResult(String status, BlockPos automaticTrack) {}

    public static CallResult call(ServerLevel level, ServerPlayer caller, BlockPos signPos, BlockPos track) {
        TrainSeries series = TrainTemplates.selected();
        List<TrainTemplate> formation = series == null ? List.of() : series.sample();
        GlobalPos station = GlobalPos.of(level.dimension(), signPos);
        if (track != null) {
            return new CallResult(CallDispatch.queue(level, caller, station, track, formation, series), null);
        }
        String failure = "no_platform_track";
        for (BlockPos candidate : nearbyCallTracks(level, signPos)) {
            if (!isCallStop(level, candidate)) continue;
            String result = CallDispatch.queue(level, caller, station, candidate, formation, series);
            if (accepted(result)) return new CallResult(result, candidate);
            if ("call_busy".equals(result) || "already_called".equals(result)) {
                return new CallResult(result, null);
            }
            if (!"invalid_track".equals(result)) {
                failure = result;
            }
        }
        return new CallResult(failure, null);
    }

    @javax.annotation.Nullable
    public static BlockPos nearestCallStop(ServerLevel level, BlockPos signPos) {
        return nearbyCallTracks(level, signPos).stream()
            .filter(candidate -> isCallStop(level, candidate))
            .findFirst().orElse(null);
    }

    private static List<BlockPos> nearbyCallTracks(ServerLevel level, BlockPos signPos) {
        return nearbyTracks(level, Vec3.atCenterOf(signPos), CALL_STOP_SEARCH_RADIUS);
    }

    private static List<BlockPos> nearbyTracks(ServerLevel level, Vec3 center, int radius) {
        BlockPos min = BlockPos.containing(center.subtract(radius, radius, radius));
        BlockPos max = BlockPos.containing(center.add(radius, radius, radius));
        List<BlockPos> tracks = new ArrayList<>();
        for (BlockPos pos : BlockPos.betweenClosed(min, max)) {
            if (Vec3.atCenterOf(pos).distanceToSqr(center) <= (double) radius * radius
                && hasLoadedChunk(level, pos) && level.getBlockState(pos).getBlock() instanceof ITrackBlock) {
                tracks.add(pos.immutable());
            }
        }
        tracks.sort(Comparator.comparingDouble(pos -> Vec3.atCenterOf(pos).distanceToSqr(center)));
        return tracks;
    }

    public static String spawnPhysics(ServerPlayer player, BlockPos track, TrainSeries series) {
        var mods = net.neoforged.fml.ModList.get();
        if (!mods.isLoaded("simurail") || !mods.isLoaded("sable")) return "command.physics_missing";
        if (series == null || series.formation().isEmpty()) return "invalid_template";
        var level = player.serverLevel();
        var tracks = track == null ? nearbyTracks(level, player.position(), MAX_SPAWN_RADIUS) : List.of(track);
        try {
            return PhysicsTrainSpawner.spawn(level, tracks, series.formation().getFirst().blueprint());
        } catch (RuntimeException | LinkageError error) {
            LOGGER.error("Could not spawn Simurail train near {}", track == null ? player.blockPosition() : track, error);
            return "spawn_failed";
        }
    }

    private record SpawnPoint(TrackGraph graph, TravellingPoint point, double distanceSquared) {}

    public static String spawnNearest(ServerPlayer player, int radius, Supplier<TrainSeries> selectSeries,
                                      Consumer<String> completed) {
        ServerLevel level = player.serverLevel();
        Vec3 center = player.position();
        radius = Math.clamp(radius, 1, MAX_SPAWN_RADIUS);
        List<SpawnPoint> points = new ArrayList<>();
        for (BlockPos track : nearbyTracks(level, center, radius)) {
            var anchor = TrainPlacement.trackAnchor(level, track);
            if (anchor != null) {
                points.add(new SpawnPoint(anchor.graph(), anchor.point(),
                    anchor.point().getPosition(anchor.graph()).distanceToSqr(center)));
            }
        }
        addNearbyCurves(level, center, radius, points);
        if (points.isEmpty()) {
            return "command.no_track";
        }
        points.sort(Comparator.comparingDouble(SpawnPoint::distanceSquared));
        return spawn(player, points, null, selectSeries, completed);
    }

    public static String spawnAt(ServerPlayer player, BlockPos track, Supplier<TrainSeries> selectSeries,
                                 Consumer<String> completed) {
        var anchor = TrainPlacement.trackAnchor(player.serverLevel(), track);
        if (anchor == null) return "command.invalid_spawn_track";
        var point = new SpawnPoint(anchor.graph(), anchor.point(), 0);
        return spawn(player, List.of(point), track, selectSeries, completed);
    }

    private static String spawn(ServerPlayer player, List<SpawnPoint> points, BlockPos track,
                                Supplier<TrainSeries> selectSeries, Consumer<String> completed) {
        var level = player.serverLevel();
        TrainSeries series = selectSeries.get();
        if (series == null) {
            return "invalid_template";
        }
        var formation = series.sample();
        var layout = TrainPlacement.layout(level, formation);
        int obstructed = 0;
        for (SpawnPoint candidate : points) {
            var reverse = TrainPlacement.reverse(candidate.graph(), candidate.point());
            for (TravellingPoint point : new TravellingPoint[] {candidate.point(), reverse}) {
                if (point == null) {
                    continue;
                }
                TrainPlacement placement = TrainPlacement.resolve(level, candidate.graph(), point, formation, layout);
                String result = placement == null ? "invalid_track" : checkPlacement(level, placement, probe(player, placement));
                if ("called".equals(result)) {
                    if (obstructed > 0) {
                        LOGGER.info("Skipped {} obstructed spawn placements for {} in {}; trying {}",
                            obstructed, series.id(), level.dimension().location(), placement.route().getFirst());
                    }
                    return TrainPreparation.queue(level, player, () -> level.getServer().getPlayerList().getPlayer(player.getUUID()) == player
                        && player.serverLevel() == level, formation,
                        () -> {
                            if (track != null) {
                                var current = TrainPlacement.trackAnchor(level, track);
                                if (current == null || current.graph() != candidate.graph()
                                    || current.point().edge != candidate.point().edge
                                    || Math.abs(current.point().position - candidate.point().position) > 1e-6) return null;
                            }
                            return TrainPlacement.resolve(level, candidate.graph(), point, formation, layout);
                        },
                        null, () -> null, series, resultAfterPreparation -> completed.accept(resultAfterPreparation.status()))
                        ? "preparing_spawn" : "call_busy";
                }
                switch (result) {
                    case "invalid_track" -> { }
                    case "obstructed" -> obstructed++;
                    default -> {
                        return result;
                    }
                }
            }
        }
        if (obstructed == 0) return track == null ? "command.no_track" : "command.invalid_spawn_track";
        LOGGER.info("Skipped {} obstructed spawn placements for {} in {} near {}",
            obstructed, series.id(), level.dimension().location(), track == null ? player.blockPosition() : track);
        return "obstructed";
    }

    private static void addNearbyCurves(ServerLevel level, Vec3 center, int radius, List<SpawnPoint> points) {
        for (TrackGraph graph : Create.RAILWAYS.trackNetworks.values()) {
            for (var location : graph.getNodes()) {
                if (!level.dimension().equals(location.getDimension())) {
                    continue;
                }
                for (var edge : graph.getConnectionsFrom(graph.locateNode(location)).values()) {
                    if (!edge.isTurn() || !edge.getTurn().isPrimary() || edge.isInterDimensional()
                        || !edge.getTurn().getBounds().inflate(radius + 1).contains(center)) {
                        continue;
                    }
                    int segments = edge.getTurn().getSegmentCount();
                    for (int segment = 1; segment < segments; segment++) {
                        var point = TrainPlacement.onEdge(edge, edge.getTurn().getSegmentT(segment));
                        Vec3 position = point.getPosition(graph);
                        double distance = position.distanceToSqr(center);
                        if (distance <= radius * radius && hasLoadedChunk(level, BlockPos.containing(position))) {
                            points.add(new SpawnPoint(graph, point, distance));
                        }
                    }
                }
            }
        }
    }

    private static boolean hasClearSpace(ServerLevel level, TrainPlacement placement) {
        return placement.route().stream().allMatch(pos -> hasLoadedChunk(level, BlockPos.containing(pos)))
            && placement.spaces().stream().allMatch(space -> hasClearSpace(level, space));
    }

    private static boolean hasLoadedChunks(ServerLevel level, AABB space) {
        BlockPos min = BlockPos.containing(space.minX, space.minY, space.minZ);
        BlockPos max = BlockPos.containing(space.maxX - 0.001, space.maxY, space.maxZ - 0.001);
        if (max.getY() < level.getMinBuildHeight() || min.getY() >= level.getMaxBuildHeight()) {
            return false;
        }
        int maxChunkX = SectionPos.blockToSectionCoord(max.getX());
        int maxChunkZ = SectionPos.blockToSectionCoord(max.getZ());
        for (int x = SectionPos.blockToSectionCoord(min.getX()); x <= maxChunkX; x++) {
            for (int z = SectionPos.blockToSectionCoord(min.getZ()); z <= maxChunkZ; z++) {
                if (!level.hasChunk(x, z)) return false;
            }
        }
        return true;
    }

    private static boolean hasClearSpace(ServerLevel level, AABB space) {
        return hasLoadedChunks(level, space)
            && level.getWorldBorder().isWithinBounds(space) && level.noCollision(space)
            && level.getEntities((net.minecraft.world.entity.Entity) null, space, entity -> !entity.isSpectator()).isEmpty();
    }

    record SpawnResult(String status, @javax.annotation.Nullable Train train) {}

    static Train probe(ServerPlayer caller, TrainPlacement placement) {
        var carriages = placement.units().stream().map(TrainPlacement.Unit::carriage).toList();
        return new Train(UUID.randomUUID(), caller.getUUID(), placement.graph(), carriages,
            placement.carriageSpacing(), true, 0);
    }

    static String checkPlacement(ServerLevel level, TrainPlacement placement, Train train) {
        if (!hasClearSpace(level, placement)) {
            LOGGER.debug("Skipping train placement in {} from {} to {}: route or carriage space is blocked or unloaded",
                level.dimension().location(), placement.route().getFirst(), placement.route().getLast());
            return "obstructed";
        }
        if (train.carriages.stream().anyMatch(Carriage::isOnIncompatibleTrack)) {
            return "invalid_track";
        }
        List<Vec3> route = placement.route();
        if (!RailTraffic.canSpawn(level, route)) return "obstructed";
        for (int index = 1; index < route.size(); index++) {
            if (train.findCollidingTrain(level, route.get(index - 1), route.get(index), level.dimension()) != null) {
                LOGGER.debug("Skipping train placement in {}: another train crosses {} to {}",
                    level.dimension().location(), route.get(index - 1), route.get(index));
                return "obstructed";
            }
        }
        return "called";
    }

    static SpawnResult register(ServerLevel level, Train train, GlobalPos station, JourneyState journey, TrainSeries series) {
        try {
            data(train).skyrail$templateId(series.id());
            Component name = series.randomName();
            train.name = name == null ? TrainNames.randomName() : name;
            if (station == null) {
                data(train).skyrail$markCommandSpawned();
            } else {
                data(train).skyrail$station(station);
                data(train).skyrail$journey(journey);
            }
            data(train).skyrail$emptySince(journey == null ? level.getServer().overworld().getGameTime() : -1);
            train.collectInitiallyOccupiedSignalBlocks();
            Create.RAILWAYS.addTrain(train);
            for (var id : train.occupiedSignalBlocks.keySet()) {
                var group = Create.RAILWAYS.signalEdgeGroups.get(id);
                if (group != null) group.trains.add(train);
            }
            Create.RAILWAYS.markTracksDirty();
            CatnipServices.NETWORK.sendToAllClients(new AddTrainPacket(train));
            return new SpawnResult("called", train);
        } catch (RuntimeException error) {
            if (Create.RAILWAYS.trains.get(train.id) == train) {
                remove(train);
            }
            LOGGER.error("Could not register train {}", train.id, error);
            return new SpawnResult("spawn_failed", null);
        }
    }

    public static List<LocatedTrain> locate(ServerLevel level, Vec3 center, int radius) {
        List<LocatedTrain> matches = new ArrayList<>();
        double maxDistanceSquared = (double) radius * radius;
        for (Train train : Create.RAILWAYS.trains.values()) {
            if (!isTemporary(data(train)) || train.invalid) {
                continue;
            }
            LocatedTrain nearest = locateCarriage(train, level, center, maxDistanceSquared);
            if (nearest != null) {
                matches.add(nearest);
            }
        }
        matches.sort(Comparator.comparingDouble(LocatedTrain::distanceSquared));
        return matches;
    }

    private static LocatedTrain locateCarriage(Train train, ServerLevel level, Vec3 center, double maxDistanceSquared) {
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
        return nearest;
    }

    public static String deleteNearest(ServerLevel level, BlockPos sign) {
        Vec3 center = sign.getCenter();
        LocatedTrain nearest = null;
        boolean tied = false;
        // 先比较所有列车，再判断最近的一列是否允许删除。
        for (Train train : Create.RAILWAYS.trains.values()) {
            if (train.invalid) continue;
            LocatedTrain candidate = locateCarriage(train, level, center, 16 * 16);
            if (candidate == null) continue;
            if (nearest == null || candidate.distanceSquared() < nearest.distanceSquared()) {
                nearest = candidate;
                tied = false;
            } else if (candidate.distanceSquared() == nearest.distanceSquared()) {
                tied = true;
            }
        }
        if (nearest == null) return "delete_none";
        if (tied) return "delete_tie";
        Train train = nearest.train();
        if (!isTemporary(data(train))) return "delete_protected";
        if (hasPassengers(train)) return "delete_occupied";
        if (CallDispatch.hasTickets(train.id) || !NavigationTrips.canRemoveAtSign(train)) return "delete_busy";
        remove(train);
        return "deleted";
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

    public static boolean isSummoned(Train train) {
        var data = data(train);
        return !data.skyrail$templateId().isEmpty() || data.skyrail$station() != null || data.skyrail$commandSpawned();
    }

    public static void boarded(Train train) {
        var data = data(train);
        if (data.skyrail$station() == null) return;
        if (data.skyrail$occupancy() == null) {
            // Older saves did not record the template bounds.
            double[] span = {0};
            train.forEachTravellingPointBackwards((wheel, spacing) -> span[0] += spacing);
            data.skyrail$occupancy(new StationOccupancy(-span[0] - 4, 4));
        }
        data.skyrail$occupancy().board();
    }

    public static void tick(ServerTickEvent.Post event) {
        RailTraffic.cleanup();
        long now = event.getServer().overworld().getGameTime();
        long emptyTimeoutTicks = Config.emptyTimeoutTicks();
        List<Train> expired = new ArrayList<>();
        HashSet<Train> ridden = null;
        for (Train train : Create.RAILWAYS.trains.values()) {
            TemporaryTrain data = data(train);
            if (!isTemporary(data) || train.invalid) continue;
            if (NavigationTrips.collecting(train)) continue;
            if (data.skyrail$station() != null && (data.skyrail$occupancy() == null || !data.skyrail$occupancy().released())
                && (data.skyrail$journey() == null || data.skyrail$journey().phase() != JourneyState.Phase.APPROACH)) {
                if (ridden == null) {
                    ridden = new HashSet<>();
                    for (var player : event.getServer().getPlayerList().getPlayers()) {
                        var vehicle = playerTrain(player);
                        if (vehicle != null) ridden.add(vehicle);
                    }
                }
                if (ridden.contains(train)) boarded(train);
            }
            if (data.skyrail$journey() == null && NavigationTrips.reserves(train)) {
                continue;
            }
            JourneyState journey = data.skyrail$journey();
            if (journey != null) {
                if (journey.graphApproach() && journey.phase() == JourneyState.Phase.APPROACH
                    && !CallDispatch.hasTickets(train.id)) {
                    CallJourney.abortApproach(train, journey, now);
                }
                if (journey.phase() == JourneyState.Phase.WAITING && NavigationTrips.holdForBoarding(train)) {
                    continue;
                }
                if (CallJourney.tick(event.getServer(), train, data, journey, hasPassengers(train), now, emptyTimeoutTicks)) {
                    expired.add(train);
                }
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
        CallDispatch.releaseCompleted();
        CallDispatch.tick(now);
        TrainPreparation.tick();
        NavigationTrips.tick(event.getServer());
    }

    public static void reset(ServerStoppingEvent event) {
        RailTraffic.reset();
        TrainPreparation.reset();
        CallDispatch.reset();
        NavigationTrips.reset();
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
        CallDispatch.release(train.id);
        train.leaveStation();
        SignalControl.release(train);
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
