package com.xkmxz.skyrail_on_call.server.train.lifecycle;

import static com.xkmxz.skyrail_on_call.server.train.lifecycle.LoadedChunks.hasLoadedChunk;

import com.mojang.logging.LogUtils;
import com.simibubi.create.Create;
import com.simibubi.create.content.trains.entity.Train;
import com.simibubi.create.content.trains.entity.TravellingPoint;
import com.simibubi.create.content.trains.graph.EdgePointType;
import com.simibubi.create.content.trains.graph.TrackEdge;
import com.simibubi.create.content.trains.graph.TrackGraph;
import com.simibubi.create.content.trains.graph.TrackNode;
import com.xkmxz.skyrail_on_call.server.train.journey.ApproachRoute;
import com.xkmxz.skyrail_on_call.block.entity.CallSignEntity;
import com.xkmxz.skyrail_on_call.config.Config.Performance;
import com.xkmxz.skyrail_on_call.config.Config.Signal;
import com.xkmxz.skyrail_on_call.config.Config;
import com.xkmxz.skyrail_on_call.server.callsign.NavigationStations.Station;
import com.xkmxz.skyrail_on_call.server.callsign.StationBindings;
import com.xkmxz.skyrail_on_call.server.train.cache.CacheManager;
import com.xkmxz.skyrail_on_call.server.train.cache.MemoryCache;
import com.xkmxz.skyrail_on_call.server.train.cache.TrackChanges.Dependencies;
import com.xkmxz.skyrail_on_call.server.train.journey.CallJourney;
import com.xkmxz.skyrail_on_call.server.train.journey.ProbeTravel;
import com.xkmxz.skyrail_on_call.server.train.navigation.NavigationTrips;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainRuntime;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainActivity;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainChange;
import com.xkmxz.skyrail_on_call.server.train.signal.SignalControl;
import com.xkmxz.skyrail_on_call.server.train.traffic.RailTraffic;
import com.xkmxz.skyrail_on_call.train.state.JourneyState;
import com.xkmxz.skyrail_on_call.train.state.StationOccupancy;
import com.xkmxz.skyrail_on_call.train.template.TrainSeries;
import com.xkmxz.skyrail_on_call.train.template.TrainTemplate;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.network.chat.Component;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

final class CallDispatch {
    static final int MIN_APPROACH = 24;
    private static final int PREFERRED_APPROACH = 48;
    private final TrainPreparation preparation;
    private final List<Call> queue = new ArrayList<>();
    private final Map<GlobalPos, Request> pendingByStation = new java.util.LinkedHashMap<>();
    private int rotation;
    private int probesLeft;
    private int rerouteRotation;
    private final DispatchBudget budget;
    private final CacheManager caches;
    private final MemoryCache<RouteKey, Snapshot> approaches;
    private long searchesStarted;
    private long sharedSearches;

    void metrics(Map<String, Long> values) {
        values.put("searched", searchesStarted);
        values.put("shared", sharedSearches);
        values.put("reused", reusedExits);
        values.put("adopted", cachedReroutes);
        values.put("warmRestored", warmRestored);
        values.put("warmFallback", warmFallback);
        values.put("restored", diskRestored);
        values.put("fallback", diskFallback);
        values.put("warming", (long) heat.queued() + (warming == null ? 0 : 1));
        values.put("warmed", warmed);
        values.put("paused", paused);
    }
    private long cachedReroutes;
    private long warmRestored;
    private long warmFallback;
    private long reusedExits;
    private long diskRestored;
    private long diskFallback;
    private final ApproachHeat heat;
    private SideSearch warming;
    private long warmed;
    private long paused;
    private final Map<Train, Tickets> approachTickets = new java.util.LinkedHashMap<>();
    private static final TicketType<UUID> TICKET = TicketType.create("skyrail_call", UUID::compareTo);

    CallDispatch(TrainPreparation preparation, DispatchBudget budget, CacheManager caches) {
        this.budget = budget;
        this.preparation = preparation;
        this.caches = caches;
        heat = new ApproachHeat(caches.storage());
        approaches = caches.register("approaches", Performance.APPROACH_CACHE::get, 20 * 60 * 10, Snapshot::weight);
        approaches.validateWith(snapshot -> snapshot.dependencies.valid());
    }

    void describe(java.util.function.Consumer<String> output) {
        caches.describe(output);
        output.accept("进站预热 pending=" + heat.queued() + " active=" + (warming != null)
            + " completed=" + warmed + " pausedTicks=" + paused);
        output.accept("进站缓存 sharedSearches=" + sharedSearches + " reusedExits=" + reusedExits
            + " diskRestored=" + diskRestored + " diskFallback=" + diskFallback);
        output.accept("队列=" + queue.size() + " 检查中=" + pendingByStation.size() + " 进站票据=" + approachTickets.size());
        for (var call : queue) {
            output.accept(call.description() + " waiting=" + call.signalWait.waiting);
        }
        pendingByStation.values().forEach(request -> output.accept(request.summary()));
        approachTickets.forEach((train, tickets) -> {
            var work = tickets.reroute;
            output.accept("train=" + train.id + " chunks=" + tickets.chunks + " retryAt=" + tickets.retryAt
                + (work == null ? "" : " rerouteBranches=" + work.branches.count + " remaining=" + work.remaining
                + " deferred=" + work.deferred.size() + " loading=" + work.extra.chunks));
        });
    }

    // 只共享轨道和道岔。不能把可移动轮点、车厢布局、信号结果或区块票据放进快照。
    record AnchorKey(TrackGraph graph, TrackEdge edge, double position,
                             boolean upsideDown, Direction axis, UUID platform, boolean positive, boolean negative,
                             int distance, int steps, int branches, int chunks) {
        static AnchorKey of(TrainPlacement.TrackAnchor anchor) {
            var graph = anchor.graph();
            var point = anchor.point();
            return new AnchorKey(graph,
                point.edge, point.position, point.upsideDown, anchor.forward(),
                anchor.platform() == null ? null : anchor.platform().id, anchor.allows(1), anchor.allows(-1),
                Performance.DISTANCE.get(), Performance.SIDE_STEPS.get(), Performance.BRANCHES.get(), Performance.CHUNKS.get());
        }
    }

    record Bounds(double minX, double maxX, double minZ, double maxZ) {
        static Bounds of(ServerLevel level) {
            var border = level.getWorldBorder();
            return new Bounds(Math.floor(border.getMinX()), Math.ceil(border.getMaxX()),
                Math.floor(border.getMinZ()), Math.ceil(border.getMaxZ()));
        }
    }

    private sealed interface RouteKey permits SideKey, HeadKey {}
    record SideKey(AnchorKey anchor, int side, ResourceKey<Level> dimension, Bounds bounds) implements RouteKey {}
    // 改道搜索遇到车头就停止，局部出口绝不能作为完整的发车点集合使用。
    private record HeadKey(SideKey side, TrackEdge incoming) implements RouteKey {}
    record Exit(double position, ApproachRoute route) {}
    record Snapshot(List<Candidate> candidates, Map<TrackEdge, List<Exit>> exits, int weight, Dependencies dependencies) {
        // 搜索和恢复完成后交出集合所有权，避免发布时遍历整个候选集。
        static Snapshot completed(List<Candidate> candidates, Map<TrackEdge, List<Exit>> exits,
                                  int weight, Dependencies dependencies) {
            return new Snapshot(java.util.Collections.unmodifiableList(candidates),
                java.util.Collections.unmodifiableMap(exits), weight, dependencies);
        }
    }

    record Candidate(TrackEdge edge, double position, boolean upsideDown,
                             int arrivalSide, int distance, Set<ChunkPos> approach,
                             ApproachRoute route, int branch) {
        TravellingPoint start() {
            return new TravellingPoint(edge.node1, edge.node2, edge, position, upsideDown);
        }

        int branchKey() {
            return arrivalSide * (branch + 1);
        }

        int deviation() {
            return Math.abs(distance - PREFERRED_APPROACH);
        }

        String description() {
            return "side=" + arrivalSide + " branch=" + branch + " distance=" + distance
                + " junctions=" + route.exits().size() + " exits=" + route.exits().entrySet().stream()
                    .sorted(Map.Entry.comparingByKey()).limit(8).toList();
        }
    }

    // Keep the original order even when an approach becomes blocked during preparation.
    // 同一次叫车的候选重试、进站或空车接客共用累计等待时间。
    private static final class SignalWait {
        int ticks;
        int age;
        long retryAt;
        boolean waiting;
        boolean counted;
    }

    private record Call(ServerLevel level, UUID caller, GlobalPos station, BlockPos stop,
                        List<TrainTemplate> formation, TrainSeries series, int side, Station reuseTarget, StationBindings.Link link,
                        SignalWait signalWait) {
        String description() {
            return "player=" + caller + " sign=" + station + " stop=" + stop + " side=" + side
                + " platform=" + (link == null ? null : link.id()) + " waitTicks=" + signalWait.ticks;
        }

        boolean matches(GlobalPos sign, UUID player) {
            return station.equals(sign) && caller.equals(player);
        }

        boolean sharesStop(GlobalPos sign, BlockPos track) {
            return station.equals(sign) || station.dimension().equals(sign.dimension()) && stop.equals(track);
        }

        boolean active(ServerPlayer player) {
            //noinspection resource
            return player != null && player.serverLevel() == level && hasLoadedChunk(level, station.pos())
                && level.getBlockEntity(station.pos()) instanceof CallSignEntity sign
                && StationBindings.get(level).at(station.pos()) == link
                && (sign.track() == null || stop.equals(sign.track()))
                && NavigationTrips.authorizedCall(player, station);
        }
    }

    boolean pending(GlobalPos station) {
        return queue.stream().anyMatch(call -> call.station.equals(station));
    }

    boolean pending(GlobalPos station, UUID caller) {
        return queue.stream().anyMatch(call -> call.matches(station, caller));
    }

    int position(GlobalPos station, UUID caller) {
        int position = 0;
        for (var call : queue) {
            if (pendingByStation.containsKey(call.station) && pendingByStation.get(call.station).call == call) continue;
            position++;
            if (call.matches(station, caller)) return position;
        }
        return 0;
    }

    void cancel(GlobalPos station, UUID caller) {
        queue.removeIf(call -> call.matches(station, caller));
        var request = pendingByStation.get(station);
        if (request != null && request.caller.equals(caller)) pendingByStation.remove(station).tickets.close();
    }

    String queue(ServerLevel level, ServerPlayer caller, GlobalPos station, BlockPos stop,
                        List<TrainTemplate> formation, TrainSeries series) {
        return queue(level, caller, station, stop, formation, series, 0, null);
    }

    String queue(ServerLevel level, ServerPlayer caller, GlobalPos station, BlockPos stop,
                        List<TrainTemplate> formation, TrainSeries series, int arrivalSide, Station reuseTarget) {
        UUID id = caller.getUUID();
        var existing = TemporaryTrains.find(level, station.pos());
        if (existing != null && id.equals(existing.owner) && !NavigationTrips.idle(existing) || queue.stream().anyMatch(call ->
            call.caller.equals(id) && call.sharesStop(station, stop))) return "already_called";
        if (queue.size() >= 64) return "call_busy";
        var call = new Call(level, id, station, stop, formation, series, arrivalSide, reuseTarget,
            StationBindings.get(level).at(station.pos()), new SignalWait());
        String status = promote(call);
        if ("call_queued".equals(status) || "preparing_call".equals(status)) queue.add(call);
        return status;
    }

    private String promote(Call call) {
        long started = System.nanoTime();
        String status = tryDispatch(call);
        TrainRuntime.debug().record("叫车", call.description() + " result=" + status
            + " elapsedUs=" + (System.nanoTime() - started) / 1000);
        return status;
    }

    private String tryDispatch(Call call) {
        for (var earlier : queue) {
            if (earlier == call) break;
            if (earlier.sharesStop(call.station, call.stop)) return "call_queued";
        }
        if (pendingByStation.size() + approachTickets.size() + NavigationTrips.pickupCount() >= Performance.DISPATCH_LIMIT.get()) return "call_queued";
        var existing = TemporaryTrains.find(call.level, call.station.pos());
        if (existing != null && !NavigationTrips.idle(existing)) return "call_queued";
        var anchor = TrainPlacement.stopAnchor(call.level, call.station, call.stop);
        if (anchor == null) return "invalid_track";
        var point = anchor.point().getPosition(anchor.graph());
        int side = call.side;
        var formation = call.formation;
        var series = call.series;
        // Only the administrator's explicit new-train request has a side but no reuse target.
        if (side == 0 || call.reuseTarget != null) {
            var match = NavigationTrips.nearestIdle(call.level, call.station, call.stop, anchor, call.reuseTarget);
            if (match != null) {
                if (existing != null && existing != match.train()
                    || stopOccupied(call.level, call.stop, point, match.train())
                    || !RailTraffic.clearStop(call.level, List.of(point), match.train())) return "call_queued";
                if (NavigationTrips.collect(call.level, call.caller, call.station, call.stop, anchor, match, call.signalWait.ticks)) {
                    return match.approach().alreadyThere() ? "called" : "approaching";
                }
            }
        }
        if (existing != null || stopOccupied(call.level, call.stop, point, null) || !RailTraffic.canSpawn(call.level, List.of(point))) {
            return "call_queued";
        }
        if (series == null && call.reuseTarget != null) {
            var player = call.level.getServer().getPlayerList().getPlayer(call.caller);
            if (player == null) return "nav.no_route";
            var fallback = TemporaryTrains.previewNavigation(player, call.station, call.stop, call.reuseTarget);
            if (fallback == null) return "nav.no_route";
            formation = fallback.formation();
            series = fallback.series();
            side = fallback.arrivalSide();
        }
        if (series == null) return "invalid_template";
        pendingByStation.put(call.station, new Request(call, anchor, side, formation, series));
        return "preparing_call";
    }

    private static boolean stopOccupied(ServerLevel level, BlockPos stop, Vec3 position, Train selected) {
        for (Train train : Create.RAILWAYS.trains.values()) {
            if (train.invalid || train == selected) {
                continue;
            }
            var data = TemporaryTrains.data(train);
            var station = data.skyrail$station();
            var journey = data.skyrail$journey();
            if (station != null && station.dimension().equals(level.dimension())) {
                var occupancy = data.skyrail$occupancy();
                if (occupancy != null && occupancy.holds(stop)) return true;
                if ((occupancy == null || occupancy.isOccupied()) && journey != null && stop.equals(journey.stop())) return true;
                if ((occupancy == null || occupancy.isOccupied()) && hasLoadedChunk(level, station.pos())
                    && level.getBlockEntity(station.pos()) instanceof CallSignEntity sign && stop.equals(sign.track())) return true;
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

    private static final class Branches {
        int count = 1;
        boolean truncated;
    }

    private static final class Probe {
        private final TravellingPoint point;
        private final Set<ChunkPos> chunks;
        private final Set<TrackNode> visited;
        private Set<ChunkPos> snapshot;
        private ApproachRoute route;
        private int steps;
        private int candidates;
        private int firstDistance;
        private int lastDistance;

        Probe(TravellingPoint start) {
            point = start;
            chunks = new LinkedHashSet<>();
            visited = new HashSet<>();
            snapshot = Set.of();
            route = ApproachRoute.EMPTY;
        }

        // 分支继承道岔前的路径，候选数量和距离按新出口独立统计。
        Probe(Probe parent, TravellingPoint previous, int choice, int branch) {
            point = TrainPlacement.copy(previous);
            this.choice = choice;
            this.branch = branch;
            chunks = new LinkedHashSet<>(parent.chunks);
            visited = new HashSet<>(parent.visited);
            snapshot = parent.snapshot;
            route = parent.route;
            steps = parent.steps;
        }

        // 统一将轮点朝向车站，反向移动半格。每次跨节点时记下正向行驶应取的出口。
        String advance(TrackGraph graph, int choice, ArrayDeque<Probe> queue, Branches branches) {
            var previous = TrainPlacement.copy(point);
            boolean[] portal = {false};
            boolean[] ambiguous = {false};
            double moved = ProbeTravel.move(point, graph, -0.5, (track, options) -> {
                var choices = new ArrayList<>(options.getSecond());
                choices.sort(Map.Entry.comparingByKey(Comparator.comparing(TrackNode::getLocation)));
                if (choice == 0) {
                    for (int i = 1; i < choices.size(); i++) {
                        if (branches.count >= Performance.BRANCHES.get()) {
                            branches.truncated = true;
                            break;
                        }
                        branches.count++;
                        queue.addLast(new Probe(this, previous, i, branches.count - 1));
                    }
                }
                if (choice >= choices.size()) ambiguous[0] = true;
                return choices.get(ambiguous[0] ? 0 : choice);
            }, point.ignoreEdgePoints(), point.ignoreTurns(), location -> {
                portal[0] = true;
                return true;
            });
            if (portal[0]) return "PORTAL";
            if (!Double.isFinite(moved) || !Double.isFinite(point.position)
                || point.edge == previous.edge && point.position >= previous.position) return "NO_PROGRESS";
            if (ambiguous[0] || point.blocked || Math.abs(moved + 0.5) > 0.001) return "TRACK_END";
            if (point.edge != previous.edge) {
                if (point.node2 != previous.node1) return "DISCONNECTED";
                if (!visited.add(previous.node1)) return "LOOP";
                if (graph.getConnectionsFrom(previous.node1).size() <= 2) return null;
                var junction = previous.node1.getLocation();
                var exits = new HashMap<>(route.exits());
                exits.put(junction, previous.node2.getLocation());
                route = new ApproachRoute(Map.copyOf(exits));
            }
            return null;
        }

        private int choice;
        private int branch;
    }

    private final class SideSearch {
        private ApproachStorage disk;
        private ApproachStorage.Restore restore;
        private final SideKey key;
        private final Dependencies dependencies;
        private final long revision;
        private final int checksum;
        private final ServerLevel level;
        private final List<Candidate> candidates = new ArrayList<>();
        private final Map<TrackEdge, List<Exit>> exits = new HashMap<>();
        private int exitCount;
        private Snapshot result;
        private boolean failed;
        private final int side;
        private final TrackGraph graph;
        private final TravellingPoint start;
        private final String detail;
        private final ArrayDeque<Probe> queue = new ArrayDeque<>();
        private final Branches branches = new Branches();
        private final int maxDistance = Performance.DISTANCE.get();
        private int stepsLeft = Performance.SIDE_STEPS.get();

        SideSearch(ServerLevel level, String description, TrainPlacement.TrackAnchor anchor, SideKey key, boolean warmup) {
            this.key = key;
            this.level = level;
            side = key.side();
            graph = anchor.graph();
            dependencies = new Dependencies(graph);
            revision = ((SignalControl.TrackRevision) graph).skyrail$revision();
            checksum = graph.getChecksum();
            var origin = anchor.point().getPosition(graph);
            detail = description + " graph=" + graph.id + " side=" + side + " origin=" + origin;
            start = side > 0 ? TrainPlacement.copy(anchor.point()) : TrainPlacement.reverse(graph, anchor.point());
            if (!anchor.allows(side) || start == null) {
                TrainRuntime.debug().record("轨道探测", detail + " distance=0 candidates=0 stop=" + origin
                    + " reason=" + (!anchor.allows(side) ? "PLATFORM_DIRECTION" : "MISSING_REVERSE"));
                return;
            }
            var initial = new Probe(TrainPlacement.copy(start));
            addChunks(initial.chunks, origin, origin, 3);
            queue.add(initial);
            if (Performance.APPROACH_CACHE.get() > 0) {
                disk = new ApproachStorage(key, caches.storage());
                restore = disk.read(budget.tick(), warmup);
            }
        }

        void finish() {
            if (disk != null) disk.save(this == warming);
            if (branches.truncated || stepsLeft < 0)
                TrainRuntime.debug().record("轨道探测", detail + " branchLimit=" + branches.truncated + " stepLimit=" + (stepsLeft < 0));
            result = Snapshot.completed(candidates, exits, candidates.size() + exitCount, dependencies);
        }

        private boolean probing;

        void step() {
            if (restore != null) {
                if (restore.advanceAndNeedsMore()) return;
                result = restore.result();
                restore = null;
                if (result != null) {
                    if (this == warming) warmRestored++;
                    else diskRestored++;
                    return;
                }
                if (this == warming) warmFallback++;
                else diskFallback++;
            }
            if (!probing) {
                probing = true;
                if (this != warming) searchesStarted++;
            }
            var probe = queue.removeFirst();
            dependencies.include(probe.point.edge);
            double length = probe.point.edge.getLength();
            if (!(length > 0) || !Double.isFinite(length) || !Double.isFinite(probe.point.position)) {
                TrainRuntime.debug().record("轨道探测", detail + " reason=INVALID_EDGE");
                return;
            }
            var previousEdge = probe.point.edge;
            if (disk != null) disk.observe(previousEdge);
            var last = probe.point.getPosition(graph);
            String reason = stepsLeft-- <= 0 ? "SEARCH_BUDGET" : probe.advance(graph, probe.choice, queue, branches);
            probe.choice = 0;
            var point = probe.point;
            if (point.edge != null && point.edge != previousEdge) {
                dependencies.include(point.edge);
                if (disk != null) disk.observe(point.edge);
            }
            Vec3 position = reason == null || "TRACK_END".equals(reason) ? point.getPosition(graph) : last;
            if (reason == null && point.edge == start.edge && !probe.visited.isEmpty()
                && point.position <= start.position + 0.001) reason = "LOOP";
            if (reason == null && !level.getWorldBorder().isWithinBounds(BlockPos.containing(position))) reason = "BORDER";
            if (reason == null) {
                addChunks(probe.chunks, position, position, 3);
                if (probe.chunks.size() > Performance.CHUNKS.get()) reason = "CHUNK_BUDGET";
            }
            if (reason == null) {
                last = position;
                if (point.edge != previousEdge && !probe.route.exits().isEmpty()) {
                    if (disk != null) disk.record(point.edge, point.position, point.upsideDown, 0, probe.branch,
                        Set.of(), probe.route);
                    exits.computeIfAbsent(point.edge, ignored -> new ArrayList<>()).add(new Exit(point.position, probe.route));
                    exitCount++;
                }
                probe.steps++;
                if (probe.steps >= MIN_APPROACH * 2 && probe.steps % 2 == 0) {
                    if (probe.snapshot.size() != probe.chunks.size()) probe.snapshot = Set.copyOf(probe.chunks);
                    int distance = probe.steps / 2;
                    if (disk != null) disk.record(point.edge, point.position, point.upsideDown, distance, probe.branch,
                        probe.snapshot, probe.route);
                    if (probe.candidates++ == 0) probe.firstDistance = distance;
                    probe.lastDistance = distance;
                    candidates.add(new Candidate(point.edge, point.position, point.upsideDown, side, distance,
                        probe.snapshot, probe.route, probe.branch));
                }
                if (probe.steps < maxDistance * 2) {
                    queue.addLast(probe);
                    return;
                }
                reason = "MAX_DISTANCE";
            }
            TrainRuntime.debug().record("轨道探测", detail + " distance=" + probe.steps * 0.5 + " last=" + last
                + " stop=" + position + " reason=" + reason + " chunks=" + probe.chunks.size()
                + " branches=" + branches.count + " candidates=" + probe.candidates + " minRequired=" + MIN_APPROACH
                + (probe.candidates == 0 ? "" : " range=" + probe.firstDistance + ".." + probe.lastDistance));
        }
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

    void tick(long now) {
        for (var iterator = queue.iterator(); iterator.hasNext();) {
            var call = iterator.next();
            var request = pendingByStation.get(call.station);
            if (request != null && request.call == call && request.finished) continue;
            var wait = call.signalWait;
            boolean expired = wait.waiting && ++wait.ticks >= Config.maxWaitTicks();
            // 总时限覆盖排队、探路和准备，持续交通冲突也必须有终点。
            if (!expired && ++wait.age < Config.maxWaitTicks() + 20 * Performance.APPROACH_SECONDS.get()) continue;
            TrainRuntime.debug().record(expired ? "等灯超时" : "派车超时", call.description());
            iterator.remove();
            if (request != null && request.call == call) pendingByStation.remove(call.station).tickets.close();
            if (expired) {
                NavigationTrips.signalTimeout(call.level.getServer(), call.caller, call.station);
            } else {
                NavigationTrips.dispatchFailed(call.caller, call.station, "call_dispatch_timeout");
                var player = call.level.getServer().getPlayerList().getPlayer(call.caller);
                if (player != null) player.displayClientMessage(Component.translatable("skyrail_on_call.call_dispatch_timeout"), true);
            }
        }
        probesLeft = Performance.PROBES.get();
        if ((budget.tick() & 1) == 0) reroute(now);
        var pending = new ArrayList<>(pendingByStation.values());
        if (!pending.isEmpty()) java.util.Collections.rotate(pending, -(rotation++ % pending.size()));
        for (var request : pending) {
            if (pendingByStation.get(request.station) != request) continue;
            try {
                if (!request.tick(now)) {
                    continue;
                }
            } catch (RuntimeException error) {
                LogUtils.getLogger().error("Could not dispatch train for {}", request.station, error);
                request.notifyCaller("spawn_failed");
            }
            TrainRuntime.debug().record("派车检查结束", request.summary());
            request.tickets.close();
            pendingByStation.remove(request.station, request);
            request.call.signalWait.retryAt = now + 20;
            if (!request.retry) queue.remove(request.call);
        }
        if ((budget.tick() & 1) != 0) reroute(now);
        if (now % 20 != 0) return;
        var waiting = queue.iterator();
        while (waiting.hasNext()) {
            var call = waiting.next();
            var current = pendingByStation.get(call.station);
            if (current != null && current.call == call) continue;
            var player = call.level.getServer().getPlayerList().getPlayer(call.caller);
            if (!call.active(player)) {
                waiting.remove();
                continue;
            }
            String status;
            if (now < call.signalWait.retryAt) continue;
            try {
                status = promote(call);
            } catch (RuntimeException error) {
                LogUtils.getLogger().error("Could not promote queued call at {}", call.station, error);
                status = "spawn_failed";
            }
            if ("called".equals(status) || "approaching".equals(status)) {
                waiting.remove();
            } else if (!TemporaryTrains.accepted(status)) {
                waiting.remove();
                NavigationTrips.dispatchFailed(call.caller, call.station, status);
            }
            if (!"call_queued".equals(status)) {
                player.displayClientMessage(Component.translatable("skyrail_on_call." + status), true);
            }
        }
    }

    void releaseCompleted() {
        var approaching = approachTickets.entrySet().iterator();
        while (approaching.hasNext()) {
            var entry = approaching.next();
            var train = entry.getKey();
            var journey = TemporaryTrains.data(train).skyrail$journey();
            if (Create.RAILWAYS.trains.get(train.id) != train || train.invalid || journey == null || journey.phase() != JourneyState.Phase.APPROACH) {
                entry.getValue().close();
                approaching.remove();
            }
        }
    }

    void junctionPending(Train train, boolean pending) {
        var tickets = approachTickets.get(train);
        if (tickets != null) tickets.junctionPending = pending;
    }

    boolean hasTickets(Train train) {
        return approachTickets.containsKey(train);
    }

    void release(Train train) {
        Tickets tickets = approachTickets.remove(train);
        if (tickets != null) {
            tickets.close();
        }
    }

    private boolean spareTime(MinecraftServer server) {
        return budget.warmupTimeLeft() && TrainRuntime.warmupAllowed(server);
    }

    void warmup(MinecraftServer server) {
        boolean allowed = TrainRuntime.warmupAllowed(server);
        if (allowed) caches.storage().allowCarriageWrites();
        if (Performance.WARMUP_STEPS.get() == 0) {
            warming = null;
            if (allowed && budget.warmupTimeLeft()) caches.storage().allowBackground(true);
            return;
        }
        if (!allowed) {
            paused++;
            return;
        }
        if (Performance.APPROACH_CACHE.get() == 0) warming = null;
        if (!pendingByStation.isEmpty() || probesLeft <= 0 || !budget.warmupTimeLeft() || caches.storage().busy()) return;
        try {
            if (Performance.APPROACH_CACHE.get() > 0) warmApproach(server);
            if (spareTime(server) && !caches.storage().busy()) TrainRuntime.geometry().preload(server);
        } catch (RuntimeException failure) {
            warming = null;
            LogUtils.getLogger().warn("Could not warm route cache", failure);
        } finally {
            if (spareTime(server)) caches.storage().allowBackground(false);
        }
    }

    private void warmApproach(MinecraftServer server) {
        if (warming == null) {
            heat.load();
            if (!spareTime(server) || caches.storage().busy()) return;
            var target = heat.peek(budget.tick());
            if (target == null || !spareTime(server) || caches.storage().busy()) return;
            if (initializeWarmup(server, target)) heat.consume();
            if (warming == null) return;
        }
        if (!spareTime(server)) return;
        var work = warming;
        if (work.start == null || Create.RAILWAYS.trackNetworks.get(work.graph.id) != work.graph
            || work.revision != ((SignalControl.TrackRevision) work.graph).skyrail$revision()
            || work.checksum != work.graph.getChecksum() || !work.key.bounds.equals(Bounds.of(work.level))
            || work.key.anchor.distance != Performance.DISTANCE.get() || work.key.anchor.steps != Performance.SIDE_STEPS.get()
            || work.key.anchor.branches != Performance.BRANCHES.get() || work.key.anchor.chunks != Performance.CHUNKS.get()) {
            warming = null;
            return;
        }
        int quota = Math.min(probesLeft, Math.min(Performance.WARMUP_STEPS.get(), Performance.REQUEST_PROBES.get()));
        while (spareTime(server)) {
            if (work.result != null) {
                if (approaches.putIfSpace(work.key, work.result)) warmed++;
                warming = null;
                return;
            }
            if (work.queue.isEmpty()) {
                work.finish();
                continue;
            }
            if (quota-- <= 0 || work.restore != null && work.restore.waiting(budget.tick())) return;
            work.step();
        }
    }

    // 只有目标失效、已命中或搜索已接管时才出队。时间不足时保留目标。
    private boolean initializeWarmup(MinecraftServer server, ApproachHeat.Target target) {
        var dimension = ResourceLocation.tryParse(target.dimension());
        if (dimension == null) return true;
        var level = server.getLevel(ResourceKey.create(Registries.DIMENSION, dimension));
        if (level == null) return true;
        var pos = BlockPos.of(target.sign());
        var stop = BlockPos.of(target.stop());
        if (!hasLoadedChunk(level, pos) || !hasLoadedChunk(level, stop)
            || !(level.getBlockEntity(pos) instanceof CallSignEntity sign)
            || sign.track() != null && !stop.equals(sign.track())) return true;
        if (!spareTime(server)) return false;
        var anchor = TrainPlacement.stopAnchor(level, GlobalPos.of(level.dimension(), pos), stop);
        if (anchor == null || !anchor.allows(target.side())) return true;
        var key = new SideKey(AnchorKey.of(anchor), target.side(), level.dimension(), Bounds.of(level));
        if (!spareTime(server)) return false;
        if (approaches.peekValid(key)) return true;
        if (!spareTime(server)) return false;
        warming = new SideSearch(level, "warmup=" + pos, anchor, key, true);
        return true;
    }

    void unload(ServerLevel level) {
        if (warming != null && warming.level == level) warming = null;
        queue.removeIf(call -> call.level == level);
        approaches.invalidateIf(key -> {
            var side = key instanceof HeadKey head ? head.side : (SideKey) key;
            return side.dimension.equals(level.dimension());
        });
        pendingByStation.values().removeIf(request -> request.tickets.releaseFor(level));
        approachTickets.values().removeIf(tickets -> tickets.releaseFor(level));
    }

    void close() {
        heat.save();
        warming = null;
        pendingByStation.values().forEach(request -> request.tickets.close());
        approachTickets.values().forEach(Tickets::close);
        queue.clear();
        pendingByStation.clear();
        approachTickets.clear();
    }

    private final class Request {
        private final ServerLevel level;
        private final UUID caller;
        private final GlobalPos station;
        private final BlockPos stop;
        private final Direction axis;
        private final TrackGraph graph;
        private final AnchorKey anchorKey;
        private final long revision;
        private final int checksum;
        private final Bounds bounds;
        private final Vec3 stopPosition;
        private final TrainPlacement.FormationLayout layout;
        private final List<TrainTemplate> formation;
        private final TrainSeries series;
        private final ArrayDeque<Candidate> candidates = new ArrayDeque<>();
        private final ArrayDeque<SideSearch> searches = new ArrayDeque<>();
        private final List<Candidate> found = new ArrayList<>();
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
        private Candidate waitingFor;
        private Iterator<Candidate> alternatives;

        private final Call call;
        private boolean retry;
        private boolean traffic;
        private boolean signalBlocked;
        private boolean invalidSignal;
        private int initialCandidates;
        private final long started = System.nanoTime();
        private final Map<String, Integer> checks = new java.util.LinkedHashMap<>();
        private String lastResult = "pending";
        private String firstSignal;
        private final Set<Integer> loggedBranches = new HashSet<>();
        private final Map<String, Integer> failures = new java.util.LinkedHashMap<>();
        private int omitted;
        private Evaluation evaluation;
        private TrainPlacement.LayoutCursor layoutCursor;
        private Candidate loadingAlternative;

        // 只跨刻保存静态几何。动态区间、交通和碰撞在提交前重新读取。
        private final class Evaluation {
            final Candidate candidate;
            final TrainPlacement placement;
            final Set<ChunkPos> chunks;
            final TravellingPoint point;
            final List<Vec3> path = new ArrayList<>();
            long charged = budget.tick();
            long screened = -1;
            boolean aligned;

            Evaluation(Candidate candidate, TrainPlacement placement, Set<ChunkPos> chunks) {
                this.candidate = candidate;
                this.placement = placement;
                this.chunks = chunks;
                point = candidate.start();
                path.add(point.getPosition(graph));
            }

            boolean samplePath() {
                while (path.size() <= candidate.distance()) {
                    if (budget.deferSample()) return false;
                    if (!CallJourney.followRoute(graph, point, 1, candidate.route())) {
                        checked("进站轨道中断");
                        evaluation = null;
                        candidates.removeFirst();
                        return false;
                    }
                    path.add(point.getPosition(graph));
                }
                return true;
            }
        }

        private TrainPlacement resolve(Candidate candidate, String phase) {
            var cursor = layoutCursor == null ? new TrainPlacement.LayoutCursor() : layoutCursor;
            return cursor.resume(level, graph, candidate.start(), formation, layout, candidate.route(), failure -> {
                String key = phase + "/" + candidate.arrivalSide() + "/" + failure.part() + "/" + failure.reason();
                int count = failures.merge(key, 1, Integer::sum);
                if (count > 6 || failures.size() > 48) {
                    omitted++;
                    return;
                }
                TrainRuntime.debug().record("布车失败", call.description() + " graph=" + graph.id + " series=" + series.id()
                    + " phase=" + phase + " side=" + candidate.arrivalSide() + " distance=" + candidate.distance()
                    + " start=" + candidate.start().getPosition(graph) + " " + failure.part()
                    + " reason=" + failure.reason() + " " + failure.detail());
            }, layoutCursor == null ? null : budget);
        }

        private void checked(String reason) {
            checks.merge(reason, 1, Integer::sum);
        }

        private String summary() {
            return call.description() + " graph=" + graph.id + " series=" + series.id() + " cars=" + formation.size()
                + " trackOffsets=" + layout.min() + ".." + layout.max() + " candidates=" + initialCandidates
                + " searching=" + searches.size() + " found=" + found.size() + " remaining=" + candidates.size() + " checks=" + checks + " slowLoads=" + slowLoads.size()
                + " sampled=" + (evaluation == null ? 0 : evaluation.path.size())
                + " failures=" + failures + " omitted=" + omitted
                + " traffic=" + traffic + " signalBlocked=" + signalBlocked + " firstSignal=" + firstSignal
                + " invalidSignal=" + invalidSignal + " preparing=" + preparing + " retry=" + retry
                + " result=" + lastResult + " elapsedMs=" + (System.nanoTime() - started) / 1_000_000;
        }

        Request(Call call, TrainPlacement.TrackAnchor anchor, int requiredSide,
                List<TrainTemplate> formation, TrainSeries series) {
            this.call = call;
            this.level = call.level;
            this.caller = call.caller;
            this.station = call.station;
            this.stop = call.stop;
            this.formation = formation;
            this.series = series;
            this.axis = anchor.forward();
            this.graph = anchor.graph();
            anchorKey = AnchorKey.of(anchor);
            revision = ((SignalControl.TrackRevision) graph).skyrail$revision();
            checksum = graph.getChecksum();
            bounds = Bounds.of(level);
            stopPosition = anchor.point().getPosition(graph);
            this.layout = TrainPlacement.layout(level, formation);
            for (int side : new int[] {1, -1}) {
                if (requiredSide != 0 && side != requiredSide) continue;
                if (!anchor.allows(side)) continue;
                if (!call.signalWait.counted && Performance.APPROACH_CACHE.get() > 0 && Performance.WARMUP_STEPS.get() > 0)
                    heat.record(station, stop, side);
                var key = new SideKey(anchorKey, side, level.dimension(), bounds);
                var cached = approaches.get(key);
                if (cached != null) {
                    found.addAll(cached.candidates());
                    continue;
                }
                var search = sharedSearch(key);
                if (search == null) search = new SideSearch(level, call.description(), anchor, key, false);
                if (!search.queue.isEmpty()) searches.add(search);
            }
            call.signalWait.counted = true;
            tickets = new Tickets(level);
        }

        private SideSearch sharedSearch(SideKey key) {
            if (warming != null && warming.level == level && warming.start != null && warming.key.equals(key)
                && warming.revision == revision && warming.checksum == checksum) {
                var work = warming;
                warming = null;
                if (work.restore != null) work.restore.promote(budget.tick());
                if (work.result == null && work.queue.isEmpty()) work.finish();
                if (work.result != null) {
                    approaches.put(key, work.result);
                    found.addAll(work.result.candidates());
                    work.queue.clear();
                }
                sharedSearches++;
                return work;
            }
            for (var pending : pendingByStation.values()) {
                if (pending.level != level) continue;
                for (var work : pending.searches) {
                    if (work.key.equals(key) && work.revision == revision && work.checksum == checksum && !work.queue.isEmpty()) {
                        sharedSearches++;
                        return work;
                    }
                }
            }
            return null;
        }

        private boolean search(long now) {
            int quota = Math.min(Performance.REQUEST_PROBES.get(), probesLeft);
            while (!searches.isEmpty()) {
                if (!budget.timeLeft()) return false;
                var side = searches.getFirst();
                if (side.failed) {
                    retry = true;
                    return false;
                }
                if (side.result == null) {
                    if (side.restore != null && side.restore.waiting(budget.tick())) return false;
                    if (quota-- <= 0) return false;
                    probesLeft--;
                    try {
                        side.step();
                    } catch (RuntimeException failure) {
                        side.failed = true;
                        throw failure;
                    }
                    if (side.queue.isEmpty()) side.finish();
                    if (side.result != null) approaches.put(side.key, side.result);
                }
                searches.removeFirst();
                if (side.result == null) searches.addLast(side);
                else found.addAll(side.result.candidates());
            }
            if (!budget.timeLeft()) return false;
            // 同一距离档内各支路轮流出一个候选，汇合到同一发车点的不同出口分别保留。
            found.sort(Comparator.comparingInt(Candidate::deviation)
                .thenComparingInt(candidate -> candidate.route().exits().size())
                .thenComparingInt(Candidate::distance)
                .thenComparingInt(candidate -> -candidate.arrivalSide())
                .thenComparingInt(Candidate::branch));
            var rounds = new ArrayList<List<Candidate>>();
            var counts = new HashMap<Integer, Integer>();
            int band = -1;
            for (var candidate : found) {
                if (candidate.deviation() / 8 != band) {
                    rounds.forEach(candidates::addAll);
                    rounds.clear();
                    counts.clear();
                    band = candidate.deviation() / 8;
                }
                int key = candidate.branchKey();
                int round = counts.merge(key, 1, Integer::sum) - 1;
                if (round == rounds.size()) rounds.add(new ArrayList<>());
                rounds.get(round).add(candidate);
            }
            rounds.forEach(candidates::addAll);
            initialCandidates = candidates.size();
            found.clear();
            loadDeadline = now + 20L * Performance.LOAD_SECONDS.get();
            return true;
        }

        private boolean trackChanged() {
            return revision != ((SignalControl.TrackRevision) graph).skyrail$revision()
                || checksum != graph.getChecksum() || Create.RAILWAYS.trackNetworks.get(graph.id) != graph
                || !bounds.equals(Bounds.of(level));
        }

        @SuppressWarnings("resource")
        boolean tick(long now) {
            ServerPlayer player = level.getServer().getPlayerList().getPlayer(caller);
            if (finished || player == null || !active(player)) {
                return true;
            }
            var anchor = TrainPlacement.stopAnchor(level, station, stop);
            if (anchor == null || anchor.graph() != graph) {
                notifyCaller("invalid_track");
                return true;
            }
            if (trackChanged() || !anchorKey.equals(AnchorKey.of(anchor))) {
                checked("轨道图变化");
                retry = true;
                return true;
            }
            if (stopOccupied(level, stop, anchor.point().getPosition(graph), null)) {
                retry = true;
                return true;
            }
            if (preparing) {
                if (now - preparationStarted < 20L * Performance.PREP_SECONDS.get()) return false;
                LogUtils.getLogger().warn("Carriage preparation timed out in {} at {} after {} ticks (series: {})",
                    level.dimension().location(), stop, now - preparationStarted, series.id());
                notifyCaller("call_preparation_timeout");
                return true;
            }
            if (loadDeadline == 0) {
                if (!search(now)) return retry;
                if (candidates.isEmpty()) {
                    TrainRuntime.debug().record("无发车点", call.description() + " graph=" + graph.id);
                    notifyCaller("no_approach");
                    return true;
                }
            }
            while (!candidates.isEmpty()) {
                Candidate candidate = candidates.getFirst();
                if (waitingFor == candidate && !tickets.ready(tickets.chunks)) {
                    if (alternatives != null) {
                        if (prioritizeLoadedCandidate()) {
                            waitingFor = null;
                            continue;
                        }
                        if (alternatives != null) return false;
                        if (now >= loadDeadline) {
                            notifyLoadTimeout();
                            return true;
                        }
                    }
                    if (now < candidateDeadline && now < loadDeadline && now < nextLoadedCandidateCheck) return false;
                }
                waitingFor = null;
                alternatives = null;
                if (loadingAlternative != null) {
                    loadingAlternative = null;
                    layoutCursor = null;
                }
                if (evaluation == null || evaluation.candidate != candidate) {
                    if (budget.deferCheck()) return false;
                    evaluation = evaluate(candidate, false);
                    if (layoutCursor != null) return false;
                    if (evaluation == null) {
                        candidates.removeFirst();
                        continue;
                    }
                }
                var work = evaluation;
                var chunks = work.chunks;
                if (work.charged != budget.tick()) {
                    if (budget.deferCheck()) return false;
                    work.charged = budget.tick();
                }
                if (work.screened < 0) {
                    if (!budget.timeLeft()) return false;
                    if (!signalsClear(candidate)) {
                        evaluation = null;
                        candidates.removeFirst();
                        continue;
                    }
                    work.screened = budget.tick();
                }
                if (!tickets.chunks.equals(chunks)) {
                    tickets.update(chunks);
                    candidateDeadline = now + 20L * Performance.CANDIDATE_SECONDS.get();
                }
                if (!tickets.ready(chunks)) {
                    if (now >= nextLoadedCandidateCheck || now >= loadDeadline) {
                        nextLoadedCandidateCheck = now + 20L * Performance.CANDIDATE_SECONDS.get();
                        alternatives = candidates.iterator();
                        alternatives.next();
                    }
                    if (alternatives != null && prioritizeLoadedCandidate()) continue;
                    if (alternatives != null) {
                        waitingFor = candidate;
                        return false;
                    }
                    if (now >= loadDeadline) {
                        notifyLoadTimeout();
                        return true;
                    }
                    if (retryingSlowCandidate || now < candidateDeadline) {
                        waitingFor = candidate;
                        return false;
                    }
                    if (firstSlowCandidate == null) {
                        firstSlowCandidate = candidate;
                    }
                    evaluation = null;
                    slowLoads.add(Set.copyOf(chunks));
                    candidates.removeFirst();
                    continue;
                }
                alternatives = null;
                if (!work.aligned) {
                    if (!budget.timeLeft()) return false;
                    if (!aligned(candidate, work.placement)) {
                        evaluation = null;
                        candidates.removeFirst();
                        continue;
                    }
                    work.aligned = true;
                }
                if (!work.samplePath() || !budget.timeLeft()) return false;
                evaluation = null;
                if ((work.screened == budget.tick() || signalsClear(candidate)) && available(player, work)) {
                    TrainRuntime.debug().record("进站选路", call.description() + " result=PREPARE " + candidate.description());
                    preparing = preparation.queue(level, player,
                        () -> pendingByStation.get(station) == this && active(player),
                        formation, () -> {
                            if (trackChanged() || !tickets.ready(tickets.chunks)) {
                                retry = true;
                                return null;
                            }
                            var current = resolve(candidate, "PREPARE");
                            return current != null && aligned(candidate, current) && signalsClear(candidate) && clearTraffic(work.path)
                                ? current : null;
                        },
                        station, () -> new JourneyState(stop, axis, 1, level.getServer().overworld().getGameTime(),
                            candidate.arrivalSide(), call.link == null ? null : call.link.id(),
                            call.signalWait.ticks).withExits(candidate.route().exits()), series, this::complete);
                    if (!preparing) {
                        retry = true;
                        return true;
                    }
                    call.signalWait.waiting = false;
                    preparationStarted = now;
                    LogUtils.getLogger().debug("Departure chunks ready in {} at {}; preparing {} carriages (series: {})",
                        level.dimension().location(), stop, formation.size(), series.id());
                    candidates.removeFirst();
                    return false;
                }
                candidates.removeFirst();
            }
            if (!retryingSlowCandidate && firstSlowCandidate != null) {
                retryingSlowCandidate = true;
                candidates.add(firstSlowCandidate);
                return false;
            }
            // 上一轮的等灯状态贯穿重试，直到本轮确认信号已解除或成功进入准备阶段。
            call.signalWait.waiting = signalBlocked;
            retry |= traffic || signalBlocked;
            if (retry) return true;
            if (invalidSignal) notifyCaller("invalid_signal_route");
            else notifyCaller(obstructed ? "obstructed" : "no_approach");
            return true;
        }

        private boolean signalsClear(Candidate candidate) {
            boolean checkSignals = Signal.SPAWN.enabled() && !graph.getPoints(EdgePointType.SIGNAL).isEmpty();
            if (checkSignals) {
                var tail = formation.getLast();
                double rear = Math.min(layout.min(), layout.offsets().getLast() - tail.bogeySpacing()
                    - tail.trailing().halfSpacing());
                var start = candidate.start();
                if (!TrainPlacement.walk(graph, start, rear, null)) {
                    checked("车尾轨道不足");
                    return false;
                }
                // 绑定站台以首轮为到站点，普通叫车牌以首转向架中心为到站点。
                double wheel = formation.getFirst().leading().halfSpacing();
                double target = candidate.distance() + (call.link == null ? wheel : 0);
                double end = Math.max(Math.max(layout.max(), wheel), target);
                var passage = CallJourney.checkApproach(graph, start, end - rear, candidate.route(), detail -> {
                    int key = candidate.branchKey();
                    if (loggedBranches.add(key)) {
                        String message = candidate.description() + " " + detail;
                        if (firstSignal == null) firstSignal = message;
                        TrainRuntime.debug().record("进站选路", call.description() + " " + message);
                    }
                });
                if (passage != SignalControl.Passage.CLEAR) {
                    checked(passage.name());
                    if (passage == SignalControl.Passage.WAIT) {
                        signalBlocked = true;
                        call.signalWait.waiting = true;
                    }
                    invalidSignal |= passage == SignalControl.Passage.INVALID;
                    return false;
                }
            }
            return true;
        }

        private boolean aligned(Candidate candidate, TrainPlacement placement) {
            if (trackChanged()) return false;
            for (var pos : placement.route()) {
                if (pos.distanceToSqr(stopPosition) < 0.25) {
                    checked("车身覆盖接客点");
                    return false;
                }
            }
            if (call.link != null) {
                // 异步准备期间站台方向或轨道可能变化，按实际首轮重新探测到站路径。
                var anchor = TrainPlacement.stopAnchor(level, station, stop);
                var head = placement.units().getFirst().wheels().getFirst();
                if (anchor == null || anchor.graph() != graph || anchor.forward() != axis
                    || !CallJourney.canApproachPlatform(anchor, head, candidate.arrivalSide(), candidate.route())) {
                    checked("站台对位失败");
                    return false;
                }
            }
            return true;
        }

        private boolean clearTraffic(List<Vec3> path) {
            boolean clear = RailTraffic.canSpawn(level, path);
            checked(clear ? "进路通过" : "交通冲突");
            traffic |= !clear;
            return clear;
        }

        private boolean available(ServerPlayer player, Evaluation work) {
            var placement = work.placement;
            String status = TemporaryTrains.checkPlacement(level, placement, TemporaryTrains.probe(player, placement));
            checked(status);
            if ("obstructed".equals(status)) {
                obstructed = true;
                traffic |= !RailTraffic.canSpawn(level, placement.route());
            }
            return "called".equals(status) && clearTraffic(work.path);
        }

        private Evaluation evaluate(Candidate candidate, boolean loadedOnly) {
            if (layoutCursor == null) layoutCursor = new TrainPlacement.LayoutCursor();
            var placement = resolve(candidate, loadedOnly ? "LOADED" : "CHECK");
            if (layoutCursor.deferred()) return null;
            layoutCursor = null;
            if (placement == null) {
                checked("布车失败");
                return null;
            }
            var chunks = requiredChunks(candidate, placement);
            if (chunks.size() > Performance.CHUNKS.get()) {
                checked("区块超限");
                return null;
            }
            if ((loadedOnly || !retryingSlowCandidate && slowLoads.contains(chunks)) && !tickets.ready(chunks)) {
                return null;
            }
            return new Evaluation(candidate, placement, chunks);
        }

        private boolean prioritizeLoadedCandidate() {
            while (loadingAlternative != null || alternatives.hasNext()) {
                if (budget.deferCheck()) return false;
                if (loadingAlternative == null) {
                    var next = alternatives.next();
                    if (!tickets.ready(next.approach())) continue;
                    loadingAlternative = next;
                }
                var candidate = loadingAlternative;
                var loaded = evaluate(candidate, true);
                if (layoutCursor != null) return false;
                loadingAlternative = null;
                if (loaded == null) continue;
                alternatives.remove();
                alternatives = null;
                candidates.addFirst(candidate);
                evaluation = loaded;
                return true;
            }
            alternatives = null;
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
            return level.getServer().getPlayerList().getPlayer(caller) == player && call.active(player);
        }

        private void complete(TemporaryTrains.SpawnResult result) {
            preparing = false;
            if (pendingByStation.get(station) != this) return;
            //noinspection resource
            long elapsed = level.getServer().overworld().getGameTime() - preparationStarted;
            loadDeadline += elapsed;
            LogUtils.getLogger().debug("Carriage preparation finished in {} at {} after {} ticks: {}",
                level.dimension().location(), stop, elapsed, result.status());
            if (result.train() != null) {
                TemporaryTrains.data(result.train()).skyrail$occupancy(
                    new StationOccupancy(layout.min(), layout.max(), stop));
                approachTickets.put(result.train(), tickets);
                tickets = new Tickets(level);
                notifyCaller("approaching");
                finished = true;
            } else if ("spawn_failed".equals(result.status())) {
                notifyCaller(result.status());
                finished = true;
            } else {
                call.signalWait.waiting |= signalBlocked;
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
            lastResult = result;
            if (!"approaching".equals(result)) {
                NavigationTrips.dispatchFailed(caller, station, result);
            }
            ServerPlayer player = level.getServer().getPlayerList().getPlayer(caller);
            if (player != null) {
                player.displayClientMessage(Component.translatable("skyrail_on_call." + result), true);
            }
        }
    }

    private void reroute(long now) {
        var active = new ArrayList<>(approachTickets.keySet());
        if (active.isEmpty()) return;
        // 每两刻获得一次派车优先权，优先轮次也要覆盖偶数辆车。
        if ((budget.tick() & 1) == 0) rerouteRotation++;
        java.util.Collections.rotate(active, -Math.floorMod(rerouteRotation, active.size()));
        for (var train : active) {
            var tickets = approachTickets.get(train);
            var journey = TemporaryTrains.data(train).skyrail$journey();
            if (journey == null || journey.phase() != JourneyState.Phase.APPROACH || !journey.graphApproach()
                || journey.direction() != 1 || train.graph == null || train.derailed || train.carriages.isEmpty()
                || TrainActivity.hasDriver(train) || !SignalControl.canReroute(train, tickets.junctionPending)) {
                tickets.cancelReroute();
                continue;
            }
            if (tickets.reroute != null && tickets.reroute.deadline > 0 && now >= tickets.reroute.deadline) {
                tickets.reroute.discard();
            }
            if (now < tickets.retryAt || !budget.timeLeft()) continue;
            try {
                var head = CallJourney.front(train, 1);
                if (head.edge == null) {
                    tickets.cancelReroute();
                    continue;
                }
                if (tickets.reroute == null) tickets.reroute = new Reroute(train, journey, head, tickets.level);
                if (!tickets.reroute.step(tickets, journey, head, now)) continue;
            } catch (RuntimeException error) {
                LogUtils.getLogger().warn("Could not reroute approaching train {}", train.id, error);
            }
            tickets.cancelReroute();
            tickets.retryAt = now + Performance.REROUTE_TICKS.get();
        }
    }

    // 每辆进站车随票据持有一个搜索游标。原进路在候选完整复核通过前始终有效。
    private final class Reroute {
        final Train train;
        final JourneyState journey;
        final TrackGraph graph;
        final long revision;
        final int checksum;
        final TravellingPoint origin;
        final SignalControl.Scan lock;
        final boolean chain = Signal.CHAIN.enabled();
        final boolean reserve = Signal.RESERVE.enabled();
        final ArrayDeque<Probe> queue = new ArrayDeque<>();
        final ArrayDeque<ApproachRoute> deferred = new ArrayDeque<>();
        final ArrayDeque<Exit> cached = new ArrayDeque<>();
        final Set<ApproachRoute> cachedRoutes = new HashSet<>();
        final Set<ApproachRoute> attempted = new HashSet<>();
        HeadKey headKey;
        final Dependencies dependencies;
        ApproachStorage.Restore restore;
        ApproachStorage localDisk;
        ApproachStorage.Restore localRestore;
        final List<Exit> discovered = new ArrayList<>();
        final Tickets extra;
        long deadline;
        boolean loading;
        final Branches branches = new Branches();
        final List<Vec3> path = new ArrayList<>();
        final Set<ChunkPos> chunks = new HashSet<>();
        int remaining = Performance.SIDE_STEPS.get();
        ApproachRoute route;
        TravellingPoint cursor;
        boolean changedExit;
        double distance;
        double sampled;

        Reroute(Train train, JourneyState journey, TravellingPoint head, ServerLevel level) {
            this.train = train;
            this.journey = journey;
            graph = train.graph;
            dependencies = new Dependencies(graph);
            revision = ((SignalControl.TrackRevision) graph).skyrail$revision();
            checksum = graph.getChecksum();
            origin = TrainPlacement.copy(head);
            lock = SignalControl.Scan.candidate(train, ApproachRoute.of(train));
            extra = new Tickets(level);
        }

        void discard() {
            extra.close();
            deadline = 0;
            cursor = null;
            route = null;
        }

        boolean step(Tickets tickets, JourneyState current, TravellingPoint head, long now) {
            if (chain != Signal.CHAIN.enabled() || reserve != Signal.RESERVE.enabled()) return true;
            if (journey != current || train.graph != graph || head.edge != origin.edge || head.position != origin.position
                || graph.getChecksum() != checksum || ((SignalControl.TrackRevision) graph).skyrail$revision() != revision
                || Create.RAILWAYS.trackNetworks.get(graph.id) != graph) return true;
            var sign = TemporaryTrains.data(train).skyrail$station();
            if (sign == null || !hasLoadedChunk(tickets.level, sign.pos())) return true;
            var stop = TrainPlacement.stopAnchor(tickets.level, sign, journey.stop());
            if (stop == null || stop.graph() != graph || !stop.allows(journey.arrivalSide())) return true;
            var state = lock.rerouteLock(head);
            if (state != SignalControl.Scan.Lock.CLEAR) return state == SignalControl.Scan.Lock.LOCKED;
            if (headKey == null) {
                var start = journey.arrivalSide() > 0 ? TrainPlacement.copy(stop.point())
                    : TrainPlacement.reverse(graph, stop.point());
                if (start == null) return true;
                queue.add(new Probe(start));
                var side = new SideKey(AnchorKey.of(stop), journey.arrivalSide(), tickets.level.dimension(), Bounds.of(tickets.level));
                headKey = new HeadKey(side, head.edge);
                var snapshot = approaches.get(side);
                if (snapshot != null) cached.addAll(snapshot.exits().getOrDefault(head.edge, List.of()));
                else if (Performance.APPROACH_CACHE.get() > 0) {
                    restore = new ApproachStorage(side, caches.storage()).read(budget.tick());
                }
                var local = approaches.get(headKey);
                if (local != null) {
                    dependencies.include(local.dependencies);
                    discovered.addAll(local.exits().get(head.edge));
                    cached.addAll(discovered);
                } else if (Performance.APPROACH_CACHE.get() > 0) {
                    localDisk = new ApproachStorage(side, caches.storage(), head.edge);
                    localRestore = localDisk.read(budget.tick());
                }
            } else if (!headKey.side().anchor().equals(AnchorKey.of(stop))
                || !headKey.side().bounds().equals(Bounds.of(tickets.level))) {
                return true;
            }
            int quota = Performance.REQUEST_PROBES.get();
            while (budget.timeLeft()) {
                if ((restore != null || localRestore != null) && cached.isEmpty() && route == null) {
                    boolean local = restore == null;
                    var reader = local ? localRestore : restore;
                    if (reader.waiting(budget.tick()) || quota-- <= 0 || probesLeft <= 0) return false;
                    probesLeft--;
                    if (reader.advanceAndNeedsMore()) continue;
                    var snapshot = reader.result();
                    if (local) localRestore = null;
                    else restore = null;
                    if (snapshot != null) {
                        diskRestored++;
                        approaches.put(local ? headKey : headKey.side(), snapshot);
                        if (local) {
                            dependencies.include(snapshot.dependencies);
                            discovered.addAll(snapshot.exits().getOrDefault(head.edge, List.of()));
                        }
                        cached.addAll(snapshot.exits().getOrDefault(head.edge, List.of()));
                    } else {
                        diskFallback++;
                    }
                    continue;
                }
                if (route != null) {
                    if (deadline != 0 && !tickets.ready(chunks)) return false;
                    if (budget.deferCheck()) return false;
                    if (cursor == null) {
                        distance = CallJourney.distanceAlongTrack(stop, train, journey, route);
                        if (!Double.isFinite(distance) || distance <= 0 || distance > Performance.DISTANCE.get()) {
                            route = null;
                            continue;
                        }
                        cursor = TrainPlacement.copy(head);
                        changedExit = false;
                        sampled = 0;
                        path.clear();
                        chunks.clear();
                        chunks.add(new ChunkPos(sign.pos()));
                        train.forEachTravellingPoint(wheel -> {
                            var pos = wheel.getPosition(graph);
                            addChunks(chunks, pos, pos, 3);
                        });
                        for (var carriage : train.carriages) {
                            carriage.forEachPresentEntity(entity -> {
                                var box = entity.getBoundingBox();
                                addChunks(chunks, new Vec3(box.minX, box.minY, box.minZ),
                                    new Vec3(box.maxX, box.maxY, box.maxZ), 1);
                            });
                        }
                    }
                    while (sampled < distance) {
                        if (budget.deferSample()) return false;
                        double step = Math.min(0.5, distance - sampled);
                        var previousEdge = cursor.edge;
                        if (!CallJourney.followRoute(graph, cursor, step, route)) break;
                        if (cursor.edge != previousEdge) {
                            var junction = cursor.node1.getLocation();
                            var old = journey.exits().get(junction);
                            if (old != null && !old.equals(cursor.node2.getLocation())) changedExit = true;
                        }
                        var pos = cursor.getPosition(graph);
                        if (!tickets.level.getWorldBorder().isWithinBounds(BlockPos.containing(pos))) break;
                        addChunks(chunks, pos, pos, 3);
                        if (chunks.size() > Performance.CHUNKS.get()) break;
                        path.add(pos);
                        sampled += step;
                    }
                    // 只比较车头前方实际走过的出口。原进路已不可解析时也允许补齐新道岔或移除失效选择。
                    if (sampled < distance || !changedExit && !tickets.junctionPending) {
                        discard();
                        continue;
                    }
                    if (!tickets.ready(chunks)) {
                        if (!loading) {
                            deferred.addLast(route);
                        } else if (CallJourney.clearReroute(train, distance, route)) {
                            var missing = new HashSet<>(chunks);
                            missing.removeAll(tickets.chunks);
                            if (missing.size() + tickets.chunks.size() <= Performance.CHUNKS.get()) {
                                extra.update(missing);
                                deadline = now + 20L * Performance.CANDIDATE_SECONDS.get();
                                return false;
                            }
                        }
                    } else if (distance == CallJourney.distanceAlongTrack(stop, train, journey, route)
                        && CallJourney.clearReroute(train, distance, route)
                        && RailTraffic.clearStop(tickets.level, path, train)) {
                        tickets.update(chunks);
                        SignalControl.release(train);
                        RailTraffic.register(train, null);
                        journey.withExits(route.exits());
                        if (cachedRoutes.contains(route)) cachedReroutes++;
                        tickets.junctionPending = false;
                        TrainRuntime.changed(train, TrainChange.NAVIGATION);
                        Create.RAILWAYS.markTracksDirty();
                        TrainRuntime.debug().record("进站选路", "train=" + train.id + " result=REROUTED distance="
                            + distance + " exits=" + route.exits().entrySet().stream().limit(8).toList());
                        return true;
                    }
                    discard();
                    continue;
                }
                // 缓存只提供候选。命中后仍走上方的距离、采样、区块、信号和交通复核。
                if (!cached.isEmpty()) {
                    if (quota-- <= 0 || probesLeft <= 0) return false;
                    probesLeft--;
                    var exit = cached.removeFirst();
                    if (exit.position() >= head.position && attempted.add(exit.route())) {
                        route = exit.route();
                        cachedRoutes.add(route);
                        reusedExits++;
                    }
                    continue;
                }
                if (queue.isEmpty() || remaining <= 0) {
                    if (!loading && (branches.truncated || !queue.isEmpty()))
                        TrainRuntime.debug().record("进站选路", "train=" + train.id + " branchLimit=" + branches.truncated
                            + " stepLimit=" + !queue.isEmpty());
                    if (deferred.isEmpty()) return true;
                    loading = true;
                    route = deferred.removeFirst();
                    continue;
                }
                if (quota-- <= 0 || probesLeft <= 0) return false;
                probesLeft--;
                remaining--;
                var probe = queue.removeFirst();
                if (localDisk != null) localDisk.observe(probe.point.edge);
                dependencies.include(probe.point.edge);
                if (probe.point.edge == head.edge && probe.point.position >= head.position) {
                    if (attempted.add(probe.route)) {
                        route = probe.route;
                        if (discovered.size() < Performance.BRANCHES.get()) {
                            discovered.add(new Exit(probe.point.position, route));
                            if (localDisk != null) {
                                localDisk.record(head.edge, probe.point.position, probe.point.upsideDown, 0,
                                    probe.branch, Set.of(), route);
                            }
                            approaches.put(headKey, new Snapshot(List.of(), Map.of(head.edge, List.copyOf(discovered)),
                                discovered.size(), dependencies));
                        }
                    }
                    continue;
                }
                String reason = probe.advance(graph, probe.choice, queue, branches);
                probe.choice = 0;
                if (reason == null && ++probe.steps <= Performance.DISTANCE.get() * 2) queue.addLast(probe);
            }
            return false;
        }

    }

    private static final class Tickets {
        private boolean junctionPending;
        private Reroute reroute;
        private long retryAt;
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

        @SuppressWarnings("BooleanMethodIsAlwaysInverted")
        boolean ready(Set<ChunkPos> required) {
            for (var chunk : required) if (!ready(chunk)) return false;
            return true;
        }

        @SuppressWarnings("BooleanMethodIsAlwaysInverted")
        boolean ready(ChunkPos chunk) {
            return level.getChunkSource().getChunkNow(chunk.x, chunk.z) != null
                && level.isPositionEntityTicking(chunk.getWorldPosition());
        }

        void cancelReroute() {
            if (reroute == null) return;
            if (reroute.localDisk != null && reroute.train.graph == reroute.graph
                && reroute.graph.getChecksum() == reroute.checksum
                && ((SignalControl.TrackRevision) reroute.graph).skyrail$revision() == reroute.revision)
                reroute.localDisk.save();
            reroute.extra.close();
            reroute = null;
        }

        boolean releaseFor(ServerLevel unloaded) {
            if (level != unloaded) return false;
            try {
                close();
            } catch (RuntimeException failure) {
                LogUtils.getLogger().warn("Could not release approach tickets in {}", level.dimension(), failure);
            }
            return true;
        }

        void close() {
            try {
                cancelReroute();
            } finally {
                update(Set.of());
            }
        }
    }
}
