package com.xkmxz.skyrail_on_call.server.train.lifecycle;

import com.mojang.logging.LogUtils;
import com.simibubi.create.Create;
import com.simibubi.create.content.trains.entity.Train;
import com.simibubi.create.content.trains.entity.TravellingPoint;
import com.simibubi.create.content.trains.graph.TrackGraph;
import com.xkmxz.skyrail_on_call.block.entity.CallSignEntity;
import com.xkmxz.skyrail_on_call.server.train.journey.CallJourney;
import com.xkmxz.skyrail_on_call.server.train.journey.NavigationTrips;
import com.xkmxz.skyrail_on_call.train.state.JourneyState;
import com.xkmxz.skyrail_on_call.train.state.StationOccupancy;
import com.xkmxz.skyrail_on_call.server.train.journey.RailTraffic;
import com.xkmxz.skyrail_on_call.train.template.TrainSeries;
import com.xkmxz.skyrail_on_call.train.template.TrainTemplate;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;

final class CallDispatch {
    private static final int LOAD_TIMEOUT = 20 * 15;
    private static final int PREPARATION_TIMEOUT = 20 * 30;
    private static final int CANDIDATE_LOAD_TIMEOUT = 20 * 4;
    private static final int MAX_CHUNKS = 64;
    private static final int MAX_REQUESTS = 8;
    private static final int MIN_APPROACH = 24;
    private static final int PREFERRED_APPROACH = 48;
    private static final Map<GlobalPos, Request> PENDING = new HashMap<>();
    private static final Map<UUID, Tickets> APPROACHING = new HashMap<>();
    private static final TicketType<UUID> TICKET = TicketType.create("skyrail_call", UUID::compareTo);

    private record Candidate(TravellingPoint start, int arrivalSide, int distance, Set<ChunkPos> approach) {}

    static boolean pending(GlobalPos station) {
        return PENDING.containsKey(station);
    }

    static boolean pending(GlobalPos station, UUID caller) {
        var request = PENDING.get(station);
        return request != null && request.caller.equals(caller);
    }

    static void cancel(GlobalPos station, UUID caller) {
        if (pending(station, caller)) PENDING.remove(station).tickets.close();
    }

    static String queue(ServerLevel level, ServerPlayer caller, GlobalPos station, BlockPos stop,
                        List<TrainTemplate> formation, TrainSeries series) {
        return queue(level, caller, station, stop, formation, series, 0);
    }

    static String queue(ServerLevel level, ServerPlayer caller, GlobalPos station, BlockPos stop,
                        List<TrainTemplate> formation, TrainSeries series, int arrivalSide) {
        if (PENDING.values().stream().anyMatch(request ->
            request.station.dimension().equals(level.dimension()) && request.stop.equals(stop))) {
            return "already_called";
        }
        var anchor = TrainPlacement.trackAnchor(level, stop);
        if (anchor == null) {
            return "invalid_track";
        }
        if (stopOccupied(level, stop, anchor.point().getPosition(anchor.graph()))) {
            return "already_called";
        }
        if (PENDING.size() + APPROACHING.size() >= MAX_REQUESTS) {
            return "call_busy";
        }
        List<Candidate> candidates = candidates(level, anchor);
        if (arrivalSide != 0) candidates.removeIf(candidate -> candidate.arrivalSide() != arrivalSide);
        if (candidates.isEmpty()) {
            return "no_approach";
        }
        candidates.sort(Comparator.comparingInt(candidate -> Math.abs(candidate.distance() - PREFERRED_APPROACH)));
        PENDING.put(station, new Request(level, caller.getUUID(), station, stop, anchor,
            formation, series, candidates));
        return "preparing_call";
    }

    private static boolean stopOccupied(ServerLevel level, BlockPos stop, Vec3 position) {
        for (Train train : Create.RAILWAYS.trains.values()) {
            if (train.invalid) {
                continue;
            }
            var data = TemporaryTrains.data(train);
            var station = data.skyrail$station();
            var journey = data.skyrail$journey();
            if (station != null && station.dimension().equals(level.dimension()) && journey != null
                && journey.phase() == JourneyState.Phase.APPROACH && journey.stop().equals(stop)) {
                return true;
            }
            // 使用车轮位置判断停车点占用，列车驶离后即可再次叫车。
            for (var carriage : train.carriages) {
                var leading = carriage.getLeadingPoint();
                var trailing = carriage.getTrailingPoint();
                if (leading.edge == null || trailing.edge == null
                    || !level.dimension().equals(leading.node1.getLocation().getDimension())
                    || !level.dimension().equals(trailing.node1.getLocation().getDimension())) {
                    continue;
                }
                Vec3 from = leading.getPosition(train.graph);
                Vec3 span = trailing.getPosition(train.graph).subtract(from);
                double length = span.length();
                if (length > 0) {
                    Vec3 axis = span.scale(1 / length);
                    double offset = Math.clamp(position.subtract(from).dot(axis), -0.5, length + 0.5);
                    if (from.add(axis.scale(offset)).distanceToSqr(position) <= 0.25) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static List<Candidate> candidates(ServerLevel level, TrainPlacement.TrackAnchor anchor) {
        List<Candidate> candidates = new ArrayList<>();
        for (int side : new int[] {1, -1}) {
            TravellingPoint scout = TrainPlacement.copy(anchor.point());
            Set<ChunkPos> route = new LinkedHashSet<>();
            for (int step = 0; step <= CallJourney.MAX_APPROACH_DISTANCE * 2; step++) {
                Vec3 position = scout.getPosition(anchor.graph());
                if (!level.getWorldBorder().isWithinBounds(BlockPos.containing(position))) {
                    break;
                }
                addChunks(route, position, position, 3);
                if (route.size() > MAX_CHUNKS) {
                    break;
                }
                if (step >= MIN_APPROACH * 2 && step % 2 == 0) {
                    var start = side > 0 ? TrainPlacement.copy(scout) : TrainPlacement.reverse(anchor.graph(), scout);
                    if (start != null) {
                        candidates.add(new Candidate(start, side, step / 2, Set.copyOf(route)));
                    }
                }
                if (!CallJourney.followTrack(anchor.graph(), scout, -side * 0.5)) {
                    break;
                }
            }
        }
        return candidates;
    }

    private static void addChunks(Set<ChunkPos> chunks, Vec3 from, Vec3 to, int margin) {
        var min = new ChunkPos(BlockPos.containing(Math.min(from.x, to.x) - margin, 0, Math.min(from.z, to.z) - margin));
        var max = new ChunkPos(BlockPos.containing(Math.max(from.x, to.x) + margin, 0, Math.max(from.z, to.z) + margin));
        for (int x = min.x; x <= max.x; x++) {
            for (int z = min.z; z <= max.z; z++) {
                chunks.add(new ChunkPos(x, z));
            }
        }
    }

    static void tick(long now) {
        var pending = PENDING.values().iterator();
        while (pending.hasNext()) {
            Request request = pending.next();
            try {
                if (!request.tick(now)) {
                    continue;
                }
            } catch (RuntimeException error) {
                LogUtils.getLogger().error("Could not dispatch train for {}", request.station, error);
                request.notifyCaller("spawn_failed");
            }
            request.tickets.close();
            pending.remove();
        }
    }

    static void releaseCompleted() {
        var approaching = APPROACHING.entrySet().iterator();
        while (approaching.hasNext()) {
            var entry = approaching.next();
            var train = Create.RAILWAYS.trains.get(entry.getKey());
            var journey = train == null ? null : TemporaryTrains.data(train).skyrail$journey();
            if (train == null || train.invalid || journey == null || journey.phase() != JourneyState.Phase.APPROACH) {
                entry.getValue().close();
                approaching.remove();
            }
        }
    }

    static boolean hasTickets(UUID train) {
        return APPROACHING.containsKey(train);
    }

    static void release(UUID train) {
        Tickets tickets = APPROACHING.remove(train);
        if (tickets != null) {
            tickets.close();
        }
    }

    static void reset() {
        PENDING.values().forEach(request -> request.tickets.close());
        APPROACHING.values().forEach(Tickets::close);
        PENDING.clear();
        APPROACHING.clear();
    }

    private static final class Request {
        private final ServerLevel level;
        private final UUID caller;
        private final GlobalPos station;
        private final BlockPos stop;
        private final Direction axis;
        private final TrackGraph graph;
        private final TrainPlacement.FormationLayout layout;
        private final List<TrainTemplate> formation;
        private final TrainSeries series;
        private final ArrayDeque<Candidate> candidates;
        private long loadDeadline;
        private long preparationStarted = -1;
        private Tickets tickets;
        private long candidateDeadline;
        private boolean obstructed;
        private boolean preparing;
        private boolean finished;
        private Candidate firstSlowCandidate;
        private final Set<Set<ChunkPos>> slowLoads = new HashSet<>();
        private boolean retryingSlowCandidate;
        private long nextLoadedCandidateCheck;

        Request(ServerLevel level, UUID caller, GlobalPos station, BlockPos stop, TrainPlacement.TrackAnchor anchor,
                List<TrainTemplate> formation, TrainSeries series, List<Candidate> candidates) {
            this.level = level;
            this.caller = caller;
            this.station = station;
            this.stop = stop;
            this.axis = anchor.forward();
            this.graph = anchor.graph();
            this.layout = TrainPlacement.layout(level, formation);
            this.formation = formation;
            this.series = series;
            this.candidates = new ArrayDeque<>(candidates);
            loadDeadline = level.getServer().overworld().getGameTime() + LOAD_TIMEOUT;
            tickets = new Tickets(level);
        }

        boolean tick(long now) {
            ServerPlayer player = level.getServer().getPlayerList().getPlayer(caller);
            if (finished || !active(player)) {
                return true;
            }
            var anchor = TrainPlacement.trackAnchor(level, stop);
            if (anchor == null || anchor.graph() != graph) {
                notifyCaller("invalid_track");
                return true;
            }
            if (stopOccupied(level, stop, anchor.point().getPosition(graph))) {
                notifyCaller("already_called");
                return true;
            }
            if (preparing) {
                if (now - preparationStarted < PREPARATION_TIMEOUT) return false;
                LogUtils.getLogger().warn("Carriage preparation timed out in {} at {} after {} ticks (series: {})",
                    level.dimension().location(), stop, now - preparationStarted, series.id());
                notifyCaller("call_preparation_timeout");
                return true;
            }
            while (!candidates.isEmpty()) {
                Candidate candidate = candidates.getFirst();
                var placement = TrainPlacement.resolve(level, graph, candidate.start(), formation, layout);
                if (placement == null) {
                    candidates.removeFirst();
                    continue;
                }
                Set<ChunkPos> chunks = requiredChunks(candidate, placement);
                if (chunks.size() > MAX_CHUNKS) {
                    candidates.removeFirst();
                    continue;
                }
                if (!retryingSlowCandidate && slowLoads.contains(chunks) && !tickets.ready(chunks)) {
                    candidates.removeFirst();
                    continue;
                }
                if (!tickets.chunks.equals(chunks)) {
                    tickets.update(chunks);
                    candidateDeadline = now + CANDIDATE_LOAD_TIMEOUT;
                }
                if (!tickets.ready(chunks)) {
                    if (now >= nextLoadedCandidateCheck || now >= loadDeadline) {
                        nextLoadedCandidateCheck = now + CANDIDATE_LOAD_TIMEOUT;
                        if (prioritizeLoadedCandidate(player)) continue;
                    }
                    if (now >= loadDeadline) {
                        notifyLoadTimeout();
                        return true;
                    }
                    if (retryingSlowCandidate || now < candidateDeadline) {
                        return false;
                    }
                    if (firstSlowCandidate == null) {
                        firstSlowCandidate = candidate;
                    }
                    slowLoads.add(Set.copyOf(chunks));
                    candidates.removeFirst();
                    continue;
                }
                String status = TemporaryTrains.checkPlacement(level, placement, TemporaryTrains.probe(player, placement));
                if ("called".equals(status) && clearApproach(candidate)) {
                    preparing = TrainPreparation.queue(level, player,
                        () -> PENDING.get(station) == this && active(player),
                        formation, () -> clearApproach(candidate)
                            ? TrainPlacement.resolve(level, graph, candidate.start(), formation, layout) : null,
                        station, () -> new JourneyState(stop, axis, 1, level.getServer().overworld().getGameTime(),
                            candidate.arrivalSide()), series, this::complete);
                    if (!preparing) {
                        notifyCaller("call_busy");
                        return true;
                    }
                    preparationStarted = now;
                    LogUtils.getLogger().debug("Departure chunks ready in {} at {}; preparing {} carriages (series: {})",
                        level.dimension().location(), stop, formation.size(), series.id());
                    candidates.removeFirst();
                    return false;
                }
                candidates.removeFirst();
                obstructed |= "obstructed".equals(status);
            }
            if (!retryingSlowCandidate && firstSlowCandidate != null) {
                retryingSlowCandidate = true;
                candidates.add(firstSlowCandidate);
                return false;
            }
            notifyCaller(obstructed ? "obstructed" : "no_approach");
            return true;
        }

        private boolean clearApproach(Candidate candidate) {
            var point = TrainPlacement.copy(candidate.start());
            var path = new ArrayList<Vec3>();
            path.add(point.getPosition(graph));
            for (int i = 0; i < candidate.distance(); i++) {
                if (!CallJourney.followTrack(graph, point, 1)) return false;
                path.add(point.getPosition(graph));
            }
            return RailTraffic.canSpawn(level, path);
        }

        private boolean prioritizeLoadedCandidate(ServerPlayer player) {
            var remaining = candidates.iterator();
            remaining.next();
            while (remaining.hasNext()) {
                Candidate candidate = remaining.next();
                if (!tickets.ready(candidate.approach())) continue;

                var placement = TrainPlacement.resolve(level, graph, candidate.start(), formation, layout);
                if (placement == null) continue;

                var chunks = requiredChunks(candidate, placement);
                if (chunks.size() > MAX_CHUNKS || !tickets.ready(chunks)) continue;

                String status = TemporaryTrains.checkPlacement(level, placement, TemporaryTrains.probe(player, placement));
                if ("called".equals(status) && clearApproach(candidate)) {
                    remaining.remove();
                    candidates.addFirst(candidate);
                    return true;
                }
                obstructed |= "obstructed".equals(status);
                remaining.remove();
            }
            return false;
        }

        private Set<ChunkPos> requiredChunks(Candidate candidate, TrainPlacement placement) {
            Set<ChunkPos> chunks = new LinkedHashSet<>(candidate.approach());
            placement.route().forEach(pos -> addChunks(chunks, pos, pos, 3));
            for (var space : placement.spaces()) {
                addChunks(chunks, new Vec3(space.minX, space.minY, space.minZ),
                    new Vec3(space.maxX, space.maxY, space.maxZ), 0);
            }
            return chunks;
        }

        private boolean active(ServerPlayer player) {
            return player != null && level.getServer().getPlayerList().getPlayer(caller) == player
                && player.serverLevel() == level && level.hasChunkAt(station.pos())
                && level.getBlockEntity(station.pos()) instanceof CallSignEntity sign
                && (sign.track() == null || stop.equals(sign.track()));
        }

        private void complete(TemporaryTrains.SpawnResult result) {
            preparing = false;
            if (PENDING.get(station) != this) return;
            long elapsed = level.getServer().overworld().getGameTime() - preparationStarted;
            loadDeadline += elapsed;
            LogUtils.getLogger().debug("Carriage preparation finished in {} at {} after {} ticks: {}",
                level.dimension().location(), stop, elapsed, result.status());
            if (result.train() != null) {
                TemporaryTrains.data(result.train()).skyrail$occupancy(
                    new StationOccupancy(layout.min(), layout.max()));
                APPROACHING.put(result.train().id, tickets);
                tickets = new Tickets(level);
                notifyCaller("approaching");
                finished = true;
            } else if ("spawn_failed".equals(result.status())) {
                notifyCaller(result.status());
                finished = true;
            } else {
                obstructed |= "obstructed".equals(result.status());
            }
        }

        private void notifyLoadTimeout() {
            var unloaded = tickets.chunks.stream().filter(chunk -> !tickets.ready(chunk)).toList();
            LogUtils.getLogger().warn("Departure chunk loading timed out in {} at {} (unready chunks: {})",
                level.dimension().location(), stop, unloaded);
            notifyCaller("call_load_timeout");
        }

        void notifyCaller(String result) {
            if (!"approaching".equals(result)) {
                NavigationTrips.dispatchFailed(caller, station, result);
            }
            ServerPlayer player = level.getServer().getPlayerList().getPlayer(caller);
            if (player != null) {
                player.displayClientMessage(Component.translatable("skyrail_on_call." + result), true);
            }
        }
    }

    private static final class Tickets {
        private final ServerLevel level;
        private final UUID id = UUID.randomUUID();
        private final Set<ChunkPos> chunks = new HashSet<>();

        Tickets(ServerLevel level) {
            this.level = level;
        }

        void update(Set<ChunkPos> required) {
            var old = chunks.iterator();
            while (old.hasNext()) {
                ChunkPos chunk = old.next();
                if (!required.contains(chunk)) {
                    level.getChunkSource().removeRegionTicket(TICKET, chunk, 2, id, true);
                    old.remove();
                }
            }
            for (ChunkPos chunk : required) {
                if (chunks.add(chunk)) {
                    level.getChunkSource().addRegionTicket(TICKET, chunk, 2, id, true);
                }
            }
        }

        boolean ready(Set<ChunkPos> required) {
            return required.stream().allMatch(this::ready);
        }

        boolean ready(ChunkPos chunk) {
            return level.getChunkSource().getChunkNow(chunk.x, chunk.z) != null
                && level.isPositionEntityTicking(chunk.getWorldPosition());
        }

        void close() {
            update(Set.of());
        }
    }

    private CallDispatch() {}
}
