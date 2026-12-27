package com.xkmxz.skyrail_on_call.server.train.lifecycle;

import com.mojang.logging.LogUtils;
import com.simibubi.create.Create;
import com.simibubi.create.content.trains.entity.TravellingPoint;
import com.xkmxz.skyrail_on_call.block.entity.CallSignEntity;
import com.xkmxz.skyrail_on_call.server.train.journey.CallJourney;
import com.xkmxz.skyrail_on_call.train.state.JourneyState;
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
    private static final int MAX_CHUNKS = 64;
    private static final int MAX_REQUESTS = 8;
    private static final int MIN_APPROACH = 24;
    private static final int PREFERRED_APPROACH = 48;
    private static final Map<GlobalPos, Request> PENDING = new HashMap<>();
    private static final Map<UUID, Tickets> APPROACHING = new HashMap<>();
    private static final TicketType<UUID> TICKET = TicketType.create("skyrail_call", UUID::compareTo);

    private record Candidate(BlockPos start, Direction forward, int arrivalSide, int distance, Set<ChunkPos> chunks) {}

    static boolean pending(GlobalPos station) {
        return PENDING.containsKey(station);
    }

    static String queue(ServerLevel level, ServerPlayer caller, GlobalPos station, BlockPos stop,
                        List<TrainTemplate> formation, TrainSeries series) {
        var anchor = TrainPlacement.trackAnchor(level, stop);
        if (anchor == null) {
            return "invalid_track";
        }
        if (PENDING.size() + APPROACHING.size() >= MAX_REQUESTS) {
            return "call_busy";
        }
        List<Candidate> candidates = candidates(level, anchor, formation);
        if (candidates.isEmpty()) {
            return "no_approach";
        }
        candidates.sort(Comparator.comparingInt(candidate -> Math.abs(candidate.distance() - PREFERRED_APPROACH)));
        PENDING.put(station, new Request(level, caller.getUUID(), station, stop, anchor.forward(),
            formation, series, candidates));
        return "preparing_call";
    }

    private static List<Candidate> candidates(ServerLevel level, TrainPlacement.TrackAnchor anchor,
                                               List<TrainTemplate> formation) {
        var layout = TrainPlacement.layout(formation);
        List<Candidate> candidates = new ArrayList<>();
        for (int side : new int[] {1, -1}) {
            TravellingPoint scout = copy(anchor.point());
            Set<ChunkPos> route = new LinkedHashSet<>();
            BlockPos previous = null;
            for (int step = 0; step <= CallJourney.MAX_APPROACH_DISTANCE * 2; step++) {
                var graph = anchor.graph();
                Vec3 position = scout.getPosition(graph);
                BlockPos rail = BlockPos.containing(position.add(0, -1, 0));
                if (!level.getWorldBorder().isWithinBounds(rail)) {
                    break;
                }
                addChunks(route, position, position, 3);
                if (route.size() > MAX_CHUNKS) {
                    break;
                }
                if (step >= MIN_APPROACH * 2 && !rail.equals(previous) && !scout.edge.isTurn()) {
                    Vec3 tangent = scout.node2.getLocation().getLocation()
                        .subtract(scout.node1.getLocation().getLocation());
                    if (Math.abs(tangent.y) < 0.001 && ((tangent.x == 0) != (tangent.z == 0))) {
                        Direction forward = Direction.getNearest(tangent.scale(side));
                        Vec3 stride = Vec3.atLowerCornerOf(forward.getNormal());
                        Vec3 center = Vec3.atBottomCenterOf(rail).add(0, 1, 0);
                        double delta = center.subtract(position).dot(stride);
                        var atCenter = copy(scout);
                        if ((Math.abs(delta) < 0.001 || CallJourney.followTrack(graph, atCenter, delta * side))
                            && atCenter.getPosition(graph).distanceToSqr(center) < 0.001) {
                            var back = copy(atCenter);
                            var front = copy(atCenter);
                            if (CallJourney.followTrack(graph, back, layout.min() * side)
                                && CallJourney.followTrack(graph, front, layout.max() * side)
                                && back.getPosition(graph).distanceToSqr(center.add(stride.scale(layout.min()))) < 0.001
                                && front.getPosition(graph).distanceToSqr(center.add(stride.scale(layout.max()))) < 0.001) {
                                Set<ChunkPos> chunks = new LinkedHashSet<>(route);
                                addChunks(chunks, back.getPosition(graph), front.getPosition(graph), 3);
                                if (chunks.size() <= MAX_CHUNKS) {
                                    candidates.add(new Candidate(rail, forward, side, step / 2, chunks));
                                }
                            }
                        }
                    }
                }
                previous = rail;
                if (!CallJourney.followTrack(anchor.graph(), scout, -side * 0.5)) {
                    break;
                }
            }
        }
        return candidates;
    }

    private static TravellingPoint copy(TravellingPoint point) {
        return new TravellingPoint(point.node1, point.node2, point.edge, point.position, point.upsideDown);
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
        private final List<TrainTemplate> formation;
        private final TrainSeries series;
        private final ArrayDeque<Candidate> candidates;
        private final long deadline;
        private Tickets tickets;
        private boolean obstructed;

        Request(ServerLevel level, UUID caller, GlobalPos station, BlockPos stop, Direction axis,
                List<TrainTemplate> formation, TrainSeries series, List<Candidate> candidates) {
            this.level = level;
            this.caller = caller;
            this.station = station;
            this.stop = stop;
            this.axis = axis;
            this.formation = formation;
            this.series = series;
            this.candidates = new ArrayDeque<>(candidates);
            deadline = level.getServer().overworld().getGameTime() + LOAD_TIMEOUT;
            tickets = new Tickets(level);
        }

        boolean tick(long now) {
            ServerPlayer player = level.getServer().getPlayerList().getPlayer(caller);
            if (player == null || player.serverLevel() != level
                || !level.hasChunkAt(station.pos())
                || !(level.getBlockEntity(station.pos()) instanceof CallSignEntity sign)
                || (sign.track() != null && !stop.equals(sign.track()))) {
                return true;
            }
            if (now >= deadline) {
                notifyCaller("call_load_timeout");
                return true;
            }
            while (!candidates.isEmpty()) {
                Candidate candidate = candidates.getFirst();
                tickets.update(candidate.chunks());
                if (!tickets.ready()) {
                    return false;
                }
                candidates.removeFirst();
                var placement = TrainPlacement.resolve(level, candidate.start(), formation, candidate.forward());
                if (placement == null) {
                    continue;
                }
                var journey = new JourneyState(stop, axis, 1, now, candidate.arrivalSide());
                String result = TemporaryTrains.spawn(level, player, station, candidate.start(), placement, journey, series);
                if ("called".equals(result)) {
                    var train = TemporaryTrains.find(level, station.pos());
                    APPROACHING.put(train.id, tickets);
                    tickets = new Tickets(level);
                    notifyCaller("approaching");
                    return true;
                }
                if ("spawn_failed".equals(result)) {
                    notifyCaller(result);
                    return true;
                }
                obstructed |= "obstructed".equals(result);
            }
            notifyCaller(obstructed ? "obstructed" : "no_approach");
            return true;
        }

        void notifyCaller(String result) {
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

        boolean ready() {
            return chunks.stream().allMatch(chunk -> level.getChunkSource().getChunkNow(chunk.x, chunk.z) != null
                && level.isPositionEntityTicking(chunk.getWorldPosition()));
        }

        void close() {
            update(Set.of());
        }
    }

    private CallDispatch() {}
}
