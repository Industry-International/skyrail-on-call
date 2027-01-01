package com.xkmxz.skyrail_on_call.server.train.journey;

import static com.xkmxz.skyrail_on_call.server.train.lifecycle.LoadedChunks.hasLoadedChunk;

import com.simibubi.create.Create;
import com.simibubi.create.content.trains.entity.Carriage;
import com.simibubi.create.content.trains.entity.CarriageBogey;
import com.simibubi.create.content.trains.graph.DimensionPalette;
import com.simibubi.create.content.trains.entity.CarriageContraption;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainIdentity;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainRuntime;
import com.xkmxz.skyrail_on_call.config.Config;
import com.xkmxz.skyrail_on_call.train.state.JourneyState;
import com.xkmxz.skyrail_on_call.train.state.StationOccupancy;
import net.minecraft.server.level.ServerLevel;
import com.simibubi.create.content.trains.entity.Train;
import com.xkmxz.skyrail_on_call.mixin.create.CarriageAccess;
import com.simibubi.create.content.trains.entity.TravellingPoint;
import com.simibubi.create.content.trains.graph.DiscoveredPath;
import com.simibubi.create.content.trains.graph.TrackEdge;
import com.xkmxz.skyrail_on_call.server.train.lifecycle.TemporaryTrains;
import com.xkmxz.skyrail_on_call.server.train.lifecycle.TrainPlacement;
import com.xkmxz.skyrail_on_call.server.callsign.NavigationStations;
import com.xkmxz.skyrail_on_call.server.callsign.StationBindings;
import net.createmod.catnip.data.Couple;
import com.xkmxz.skyrail_on_call.train.state.JourneyState.Phase;
import com.xkmxz.skyrail_on_call.train.TrackGeometry;
import java.util.HashMap;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Map;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

public final class NavigationTrips {
    private static final int RESULT_TICKS = 10 * 20;
    private static final Map<UUID, Trip> TRIPS = new HashMap<>();
    private static final Map<UUID, Trip> ACTIVE_BY_TRAIN = new HashMap<>();
    private static final Map<GlobalPos, List<Trip>> ACTIVE_BY_SIGN = new HashMap<>();
    private static boolean indexDirty;

    private static final Map<UUID, CollectionRun> COLLECTIONS = new HashMap<>();

    private record CollectionRun(MinecraftServer server, UUID caller, JourneyState waiting, Trip trip) {}

    public record Match(Train train, Plan approach, Plan onward) {}

    public static boolean collecting(Train train) {
        var run = COLLECTIONS.get(train.id);
        return run != null && run.trip.instance == train;
    }

    public static int pickupCount() {
        return COLLECTIONS.size();
    }

    @SuppressWarnings("BooleanMethodIsAlwaysInverted")
    public static boolean idle(Train train) {
        return idle(train, false);
    }

    public static boolean canRemoveAtSign(Train train) {
        return !collecting(train) && !holdForBoarding(train) && idle(train, true);
    }

    private static boolean idle(Train train, boolean allowWaiting) {
        var data = TemporaryTrains.data(train);
        if (!TemporaryTrains.isTemporary(data) || !TrainActivity.onTrack(train)
            || train.carriages.isEmpty() || Math.abs(train.speed) > 0.001 || train.speedBeforeStall != null
            || TrainActivity.isNavigating(train) || train.runtime.getSchedule() != null
            || TrainActivity.hasDriver(train) || DriverCruise.gear(train) > 0
            || TemporaryTrains.hasPassengers(train)) return false;
        var journey = data.skyrail$journey();
        return journey == null || journey.phase() == Phase.EMPTY
            || allowWaiting && journey.phase() == Phase.WAITING
            || journey.phase() == Phase.MANUAL && journey.carriedPassenger();
    }

    public static Match nearestIdle(ServerLevel level, GlobalPos sign, BlockPos track,
                                    TrainPlacement.TrackAnchor anchor, NavigationStations.Station target) {
        var pickup = GlobalPos.of(level.dimension(), track);
        Match best = null;
        for (var located : TemporaryTrains.locate(level, Vec3.atCenterOf(track), 256)) {
            var train = located.train();
            if (train.graph != anchor.graph() || !idle(train)) continue;
            var approach = plan(level.getServer(), train, pickup, sign);
            if (approach == null || !approach.alreadyThere() && approach.geometry.length == 0
                || best != null && Math.abs(approach.path.distance) >= Math.abs(best.approach.path.distance)) continue;
            Plan onward = null;
            if (target != null) {
                var parked = approach.alreadyThere() ? train : projectArrival(train, approach);
                if (parked == null) continue;
                onward = plan(level.getServer(), parked, target.target(), target.sign(), hasRearCab(train));
                if (onward == null) continue;
            }
            best = new Match(train, approach, onward);
            if (approach.alreadyThere()) break;
        }
        return best;
    }

    // Project a detached wheel set along the selected branches. Never move the live train during preview.
    private static Train projectArrival(Train train, Plan approach) {
        var dimensions = new DimensionPalette();
        var cars = new ArrayList<Carriage>();
        for (var car : train.carriages) {
            var front = CarriageBogey.read(car.leadingBogey().write(dimensions), train.graph, dimensions);
            var rear = car.isOnTwoBogeys()
                ? CarriageBogey.read(car.trailingBogey().write(dimensions), train.graph, dimensions) : null;
            cars.add(new Carriage(front, rear, car.bogeySpacing));
        }
        var probe = new Train(UUID.randomUUID(), train.owner, train.graph, cars,
            new ArrayList<>(train.carriageSpacing), train.doubleEnded, 0);
        var wheels = new ArrayList<TravellingPoint>();
        probe.forEachTravellingPoint(wheels::add);
        double distance = approach.path.distance;
        if (!Double.isFinite(distance)) return null;
        if (distance < 0) java.util.Collections.reverse(wheels);
        var branches = new java.util.ArrayDeque<>(approach.path.path);
        TravellingPoint.ITrackSelector selector = (graph, options) -> {
            var next = branches.pollFirst();
            if (next != null) {
                var edge = graph.getConnection(next);
                for (var option : options.getSecond()) if (option.getValue() == edge) return option;
            }
            return options.getSecond().getFirst();
        };
        while (Math.abs(distance) > 0.0001) {
            double step = Math.clamp(distance, -1, 1);
            TravellingPoint previous = null;
            for (var wheel : wheels) {
                if (wheel.edge == null) return null;
                wheel.travel(train.graph, step, previous == null ? selector : wheel.follow(previous));
                if (wheel.blocked || wheel.edge.isInterDimensional()) return null;
                previous = wheel;
            }
            distance -= step;
        }
        return approach.station.aligns(probe, approach.arrivalEnd) ? probe : null;
    }

    public static boolean collect(ServerLevel level, UUID caller, GlobalPos sign, BlockPos stop,
                                  TrainPlacement.TrackAnchor anchor, Match match, int signalWaitTicks) {
        var train = match.train;
        if (!idle(train) || Create.RAILWAYS.trains.get(train.id) != train) return false;
        //noinspection resource
        long now = level.getServer().overworld().getGameTime();
        var approach = match.approach;
        var waiting = new JourneyState(stop, anchor.forward(), approach.arrivalEnd, now, 0,
            anchor.platform() == null ? null : anchor.platform().id);
        var trip = new Trip(sign, GlobalPos.of(level.dimension(), stop), train.name, train, "pickup", now + 3600);
        trip.signalWaitTicks = signalWaitTicks;
        trip.plan = approach;
        trip.wasPaused = train.runtime.paused;
        if (approach.alreadyThere() ? !approach.arrive(train) : !start(train, approach)) return false;
        var run = new CollectionRun(level.getServer(), caller, waiting, trip);
        COLLECTIONS.put(train.id, run);
        TrainRuntime.protectionChanged(train);
        double span = RailTraffic.span(train);
        double offset = approach.arrivalEnd < 0 ? span : 0;
        var occupancy = new StationOccupancy(offset - span - 4, offset + 4, stop);
        TemporaryTrains.bindCall(train, caller, sign, occupancy);
        if (approach.alreadyThere()) boardAtStop(train, run, now);
        return true;
    }

    private static void boardAtStop(Train train, CollectionRun run, long now) {
        COLLECTIONS.remove(train.id, run);
        train.runtime.paused = run.trip.wasPaused;
        CallJourney.drive(train, 0);
        var waiting = run.waiting;
        waiting.enterPhase(Phase.WAITING, now);
        StationStops.of(train).leaveOrigin(run.trip.plan.end(), waiting.direction());
        TemporaryTrains.data(train).skyrail$journey(waiting);
        Create.RAILWAYS.markTracksDirty();
    }

    public static void interruptTemporary(Train train) {
        if (TrainIdentity.of(train) != TrainIdentity.TEMPORARY) return;
        cancelCollection(train);
        var trip = activeTrip(train);
        if (trip != null) {
            release(train, trip);
            finish(null, trip, "interrupted");
        }
    }

    private static void cancelCollection(Train train) {
        var run = collecting(train) ? COLLECTIONS.remove(train.id) : null;
        if (run != null) release(train, run.trip);
        releaseCall(train);
    }

    static void releaseCall(Train train) {
        var data = TemporaryTrains.data(train);
        if (!TemporaryTrains.isTemporary(data)) return;
        data.skyrail$journey(null);
        data.skyrail$markCommandSpawned();
        data.skyrail$station(null);
        data.skyrail$emptySince(-1);
        Create.RAILWAYS.markTracksDirty();
    }

    private static void cancelCall(MinecraftServer server, UUID caller, Trip trip) {
        if (trip.origin == null || !trip.available()) return;
        TemporaryTrains.cancelNavigationCall(trip.origin, caller);
        if (!trip.phase.equals("preparing") && !trip.phase.equals("boarding")) return;
        var level = server.getLevel(trip.origin.dimension());
        var train = level == null ? null : TemporaryTrains.find(level, trip.origin.pos());
        if (train == null || !caller.equals(train.owner) || trip.train != null && trip.instance != train) return;
        var journey = TemporaryTrains.data(train).skyrail$journey();
        if (collecting(train) || journey != null && journey.phase() == Phase.WAITING) {
            cancelCollection(train);
        }
    }

    private static void tickCollections(MinecraftServer server, long now) {
        for (var run : List.copyOf(COLLECTIONS.values())) {
            var trip = run.trip;
            var train = trip.currentTrain();
            if (train == null) {
                COLLECTIONS.remove(trip.train, run);
                continue;
            }
            if (trip.signalTimeout(train)) {
                cancelCollection(train);
                signalTimeout(server, run.caller, trip.origin);
                continue;
            }
            var player = server.getPlayerList().getPlayer(run.caller);
            if (trip.passing != null || heldForPassing(train) || RailTraffic.waiting(train)
                || SignalControl.pauseTimeout(train)) trip.deadline++;
            if (player == null || train.invalid || train.derailed || TrainIdentity.of(train) != TrainIdentity.TEMPORARY
                || now > trip.deadline || !trip.followingPlan(train) || TrainActivity.hasDriver(train)) {
                cancelCollection(train);
                if (player != null) player.displayClientMessage(Component.translatable("skyrail_on_call.call_approach_failed"), true);
            } else if (trip.passing != null) {
                trip.passing.tick(train, trip, now);
            }
        }
    }

    public static Component text(String key, Object... args) {
        return Component.translatable("skyrail_on_call.nav." + key, args);
    }

    public static Trip get(ServerPlayer player, GlobalPos origin, UUID train) {
        Trip trip = TRIPS.get(player.getUUID());
        if (trip == null || trip.active() && !trip.available()) return null;
        // 原叫车牌可继续展示中断结果，同 UUID 的新车不能继承旧行程。
        if (origin != null) return origin.equals(trip.origin) ? trip : null;
        return train != null && train.equals(trip.train) && trip.available() ? trip : null;
    }

    public static Train boardingClaimedTrain(GlobalPos sign, BlockPos track) {
        for (var trip : atSign(sign)) {
            if (!trip.phase.equals("boarding") || trip.pickup == null || trip.claimant == null
                || !sign.equals(trip.pickup.sign()) || !track.equals(trip.pickup.track())) continue;
            var train = trip.currentTrain();
            if (train != null && !train.invalid && trip.claimant.equals(TemporaryTrains.data(train).skyrail$claimant())) {
                return train;
            }
        }
        return null;
    }

    public static Train inboundTrain(GlobalPos sign) {
        for (var trip : atSign(sign)) {
            if (trip.train != null && (trip.phase.equals("travel") && sign.equals(trip.destinationSign)
                || trip.phase.equals("pickup") && trip.pickup != null && sign.equals(trip.pickup.sign()))) {
                var train = trip.currentTrain();
                if (train != null) return train;
            }
        }
        return null;
    }

    public static boolean usesSign(GlobalPos sign) {
        for (var trip : atSign(sign)) if (trip.available()) return true;
        return false;
    }

    private static List<Trip> atSign(GlobalPos sign) {
        refreshIndexes();
        return ACTIVE_BY_SIGN.getOrDefault(sign, List.of());
    }

    private static void indexSign(GlobalPos sign, Trip trip) {
        if (sign == null) return;
        var trips = ACTIVE_BY_SIGN.computeIfAbsent(sign, key -> new ArrayList<>());
        if (trips.isEmpty() || trips.getLast() != trip) trips.add(trip);
    }

    public static boolean busy(ServerPlayer player, UUID train) {
        var own = registryTrip(player);
        return own != null && own.active() && own.available() || train != null && activeByTrain(train) != null;
    }

    private static void register(ServerPlayer player, Trip trip) {
        var previous = TRIPS.put(player.getUUID(), trip);
        if (previous != null) TrainRuntime.protectionChanged(previous.instance);
        invalidateIndexes(trip);
    }

    private static Trip activeByTrain(UUID id) {
        var run = COLLECTIONS.get(id);
        if (run != null && run.trip.currentTrain() != null) return run.trip;
        refreshIndexes();
        var trip = ACTIVE_BY_TRAIN.get(id);
        return trip != null && trip.currentTrain() != null ? trip : null;
    }

    private static void invalidateIndexes(Trip trip) {
        indexDirty = true;
        TrainRuntime.protectionChanged(trip.instance);
    }

    private static void refreshIndexes() {
        if (!indexDirty) return;
        ACTIVE_BY_TRAIN.clear();
        ACTIVE_BY_SIGN.clear();
        for (var trip : TRIPS.values()) {
            if (!trip.active() || !trip.available()) continue;
            if (trip.train != null) ACTIVE_BY_TRAIN.putIfAbsent(trip.train, trip);
            indexSign(trip.origin, trip);
            indexSign(trip.destinationSign, trip);
            if (trip.pickup != null) indexSign(trip.pickup.sign(), trip);
        }
        indexDirty = false;
    }

    public static final class Trip {
        public final GlobalPos origin;
        public final GlobalPos target;
        public final Component name;
        public UUID train;
        private Train instance;
        public String phase;
        public Plan plan;
        public GlobalPos destinationSign;
        public Component failure;
        private long deadline;
        private int signalWaitTicks;
        private int resultTicks = RESULT_TICKS;

        private NavigationStations.Station pickup;
        private boolean administrator;
        private UUID claimant;
        private boolean wasPaused;
        private boolean remoteCall;
        PassingMove passing;

        private void bind(Train instance) {
            this.instance = instance;
            train = instance == null ? null : instance.id;
        }

        public Train currentTrain() {
            return instance != null && Create.RAILWAYS.trains.get(train) == instance ? instance : null;
        }

        public boolean missingTrainOwnedBy(UUID owner) {
            return instance != null && currentTrain() == null
                && owner.equals(TemporaryTrains.data(instance).skyrail$claimant());
        }

        private boolean available() {
            return train == null || currentTrain() != null;
        }

        private boolean signalTimeout(Train train) {
            return (phase.equals("pickup") || remoteCall && phase.equals("travel"))
                && followingPlan(train) && SignalControl.stoppedAtSignal(train)
                && ++signalWaitTicks >= Config.maxWaitTicks();
        }

        public String passingStatus() {
            if (passing == null) return "";
            return passing.parked ? "passing_wait" : "retreat";
        }

        private boolean followingPlan(Train current) {
            if (current == null) return false;
            if (passing == null) return current.navigation.destination == plan.destination;
            if (current.invalid || current.derailed || TrainActivity.hasDriver(current)
                || !plan.destination.isOn(current.graph) || !passing.retreat.destination.isOn(current.graph)) return false;
            return passing.parked ? current.navigation.destination == null && Math.abs(current.speed) < 0.01
                : current.navigation.destination == passing.retreat.destination;
        }

        private Trip(GlobalPos origin, GlobalPos target, Component name, Train train, String phase, long deadline) {
            this.origin = origin;
            this.target = target;
            this.name = name;
            bind(train);
            this.phase = phase;
            this.deadline = deadline;
        }

        public boolean retained() {
            return TRIPS.containsValue(this);
        }

        public NavigationStations.Station pickupStation() { return pickup; }

        public boolean approachingPickup() {
            return pickup != null && (phase.equals("pickup") || phase.equals("boarding"));
        }

        public boolean active() {
            return phase.equals("pickup") || phase.equals("preparing") || phase.equals("boarding") || phase.equals("travel");
        }
    }

    public record Plan(RemoteTrackDestination destination, DiscoveredPath path, long[] geometry,
                       RemoteTrackDestination station, int arrivalEnd) {
        public Vec3 end() { return station.location; }

        public boolean arrive(Train train) {
            return station.aligns(train, arrivalEnd) && station.dock(train);
        }

        public boolean alreadyThere() { return path.distance == 0; }
    }

    static long[] route(RemoteTrackDestination destination, DiscoveredPath path, TravellingPoint front) {
        var graph = destination.graph;
        boolean backwards = path.distance < 0;
        TrackEdge edge = backwards ? graph.getConnectionsFrom(front.node2).get(front.node1) : front.edge;
        if (edge == null || edge.getLength() <= 0) return new long[0];
        double from = backwards ? edge.getLength() - front.position : front.position;
        int branch = 0;
        var visited = new HashSet<TrackEdge>();
        var curves = new ArrayList<TrackGeometry>();
        while (edge != null && !edge.isInterDimensional() && edge.getLength() > 0 && visited.add(edge)) {
            double length = edge.getLength();
            boolean last = edge == destination.edge && branch == path.path.size()
                && destination.getLocationOn(edge) >= from - 1e-6;
            double to = last ? destination.getLocationOn(edge) : length;
            curves.add(TrackGeometry.of(graph, edge, Math.clamp(from / length, 0, 1), Math.clamp(to / length, 0, 1)));
            if (curves.size() > 8192) return new long[0];
            if (last) return TrackGeometry.encode(curves);
            // Create only records the selected edge at junctions with multiple continuations.
            TrackEdge next = null;
            TrackEdge selected = branch < path.path.size() ? graph.getConnection(path.path.get(branch)) : null;
            int options = 0;
            for (var candidate : graph.getConnectionsFrom(edge.node2).values()) {
                if (candidate.node2 == edge.node1 || !edge.canTravelTo(candidate)) continue;
                options++;
                if (next == null || candidate == selected) next = candidate;
            }
            if (options > 1) {
                if (next != selected) return new long[0];
                branch++;
            }
            edge = next;
            from = 0;
        }
        return new long[0];
    }

    public static Plan plan(MinecraftServer server, Train train, GlobalPos target, GlobalPos sign) {
        return plan(server, train, target, sign, train != null && hasRearCab(train));
    }

    public static Plan plan(MinecraftServer server, Train train, GlobalPos target, GlobalPos sign, boolean rearCab) {
        boolean exact = sign != null;
        if (train == null || train.graph == null || train.derailed || train.carriages.isEmpty()) return null;
        var front = CallJourney.front(train, 1);
        var rear = CallJourney.front(train, -1);
        if (front.node1 == null || front.edge == null || rear.node1 == null || rear.edge == null
            || !target.dimension().equals(front.node1.getLocation().getDimension())
            || !target.dimension().equals(rear.node1.getLocation().getDimension())) return null;
        Vec3 point = Vec3.atBottomCenterOf(target.pos());
        var level = server.getLevel(target.dimension());
        if (level == null) return null;
        var bindings = StationBindings.get(level);
        var link = exact ? bindings.at(sign.pos()) : null;
        if (link != null) {
            if (!link.track().equals(target.pos())) return null;
            var platform = link.station(train.graph);
            var anchor = TrainPlacement.platformAnchor(train.graph, platform);
            if (anchor == null) return null;
            var pointOnTrack = anchor.point();
            var opposite = train.graph.getConnection(Couple.create(pointOnTrack.node2, pointOnTrack.node1));
            if (opposite == null) return null;
            boolean positive = anchor.allows(1);
            var edge = positive ? pointOnTrack.edge : opposite;
            var reverse = positive ? opposite : pointOnTrack.edge;
            var station = new RemoteTrackDestination(train.graph, edge, reverse,
                platform.getLocationOn(edge) / edge.getLength(), bindings, link);
            // 绑定站台固定使用编组首轮，双驾驶室也不能用尾端代替。
            if (train.speed == 0 && station.aligns(train, 1)) {
                return new Plan(station, new DiscoveredPath(0, 0, new ArrayList<>(), station),
                    new long[0], station, 1);
            }
            return planFromEnd(train, station, station, true, 1);
        }
        boolean bound = exact && hasLoadedChunk(level, target.pos());
        List<RemoteTrackDestination> candidates;
        if (bound) {
            var anchor = TrainPlacement.trackAnchor(level, target.pos());
            if (anchor == null || anchor.graph() != train.graph) return null;
            var stop = anchor.point();
            var reverse = train.graph.getConnection(Couple.create(stop.node2, stop.node1));
            if (reverse == null) return null;
            double fraction = Math.clamp(stop.position / stop.edge.getLength(), 0.00001, 0.99999);
            candidates = List.of(new RemoteTrackDestination(train.graph, stop.edge, reverse, fraction),
                new RemoteTrackDestination(train.graph, reverse, stop.edge, 1 - fraction));
        } else {
            candidates = RegistryTrainControls.nearbyTargets(train, target.dimension(), point, false);
        }
        double[] span = {0};
        train.forEachTravellingPointBackwards((wheel, spacing) -> span[0] += spacing);
        Plan best = null;
        for (var station : candidates) {
            if (!bound && station.location.distanceToSqr(point) > (exact ? 0.26 : 1024)) break;
            int parkedEnd = station.aligns(train, 1) ? 1 : rearCab && station.aligns(train, -1) ? -1 : 0;
            if (parkedEnd != 0 && Math.abs(train.speed) <= 0.01) {
                return new Plan(station, new DiscoveredPath(0, 0, new ArrayList<>(), station),
                    new long[0], station, parkedEnd);
            }
            Plan forward = planFromEnd(train, station, station, true, 1);
            var reverseStop = !rearCab && span[0] > 0 ? station.offsetAlongTrack(span[0]) : station;
            Plan backward = reverseStop == null ? null : planFromEnd(train, station, reverseStop, false, rearCab ? -1 : 1);
            Plan candidate = shorter(forward, backward);
            if (exact && rearCab && Math.abs(train.speed) <= 0.01 && span[0] > 0
                && station.location.distanceToSqr(front.getPosition(train.graph)) <= Math.pow(span[0] + 1, 2)) {
                // 站点在车身下方时，让行进端越过站点一个轮距跨度，另一端正好停在站点。
                var beyond = station.offsetAlongTrack(span[0]);
                if (beyond != null) {
                    for (int direction : new int[]{1, -1}) {
                        var adjustment = planFromEnd(train, station, beyond, direction > 0, -direction);
                        if (adjustment != null && Math.abs(adjustment.path.distance) <= span[0]) {
                            candidate = shorter(candidate, adjustment);
                        }
                    }
                }
            }
            if (!bound && candidate != null) return candidate;
            best = shorter(best, candidate);
        }
        return best;
    }

    private static Plan shorter(Plan first, Plan second) {
        if (first == null) return second;
        return second == null || Math.abs(first.path.distance) <= Math.abs(second.path.distance) ? first : second;
    }

    static Plan planFromEnd(Train train, RemoteTrackDestination station, RemoteTrackDestination stop,
                                    boolean forward, int arrivalEnd) {
        var path = stop.findPath(train, forward);
        if (path == null || path.distance == 0) return null;
        var geometry = route(stop, path, CallJourney.front(train, forward ? 1 : -1));
        return new Plan(stop, path, geometry, station, arrivalEnd);
    }

    private static boolean hasRearCab(Train train) {
        if (train.carriages.isEmpty()) return false;
        var carriage = train.carriages.getLast();
        var entity = carriage.anyAvailableEntity();
        if (entity != null && entity.getContraption() instanceof CarriageContraption body) {
            return body.hasBackwardControls();
        }
        var saved = ((CarriageAccess) carriage).skyrail$storedEntity();
        return saved != null && saved.getCompound("Contraption").getBoolean("BackControls");
    }

    public static boolean start(ServerPlayer player, Train train, GlobalPos target, GlobalPos destinationSign, Component name, Plan plan) {
        if (train == null || busy(player, train.id)
            || TemporaryTrains.hasPassengers(train) && TemporaryTrains.playerTrain(player) != train
            || !start(train, plan)) return false;
        var trip = new Trip(null, target, name, train, "travel", Long.MAX_VALUE);
        trip.plan = plan;
        trip.destinationSign = destinationSign;
        register(player, trip);
        return true;
    }

    public static Trip registryTrip(ServerPlayer player) {
        return TRIPS.get(player.getUUID());
    }

    public static Trip remoteCallTrip(ServerPlayer player, UUID train) {
        var trip = registryTrip(player);
        return trip != null && trip.remoteCall && trip.available() && trip.train.equals(train) ? trip : null;
    }

    static void recordRemoteCall(ServerPlayer player, Train train, GlobalPos target, Plan plan, boolean wasPaused) {
        if (TrainIdentity.of(train) == TrainIdentity.TEMPORARY) cancelCollection(train);
        var name = Component.literal(target.pos().toShortString());
        var trip = new Trip(null, target, name, train, plan == null ? "arrived" : "travel",
            plan == null ? Long.MAX_VALUE : maxSignalDeadline(train));
        trip.plan = plan;
        trip.remoteCall = true;
        trip.wasPaused = wasPaused;
        RailTraffic.register(train, plan);
        register(player, trip);
    }

    @SuppressWarnings("resource")
    private static long maxSignalDeadline(Train train) {
        var entity = train.carriages.isEmpty() ? null : train.carriages.getFirst().anyAvailableEntity();
        var server = entity == null ? null : entity.level().getServer();
        if (server == null) return Long.MAX_VALUE;
        return server.overworld().getGameTime() + Config.maxWaitTicks();
    }

    public static Trip activeTrip(Train train) {
        var trip = activeByTrain(train.id);
        return trip != null && trip.instance == train ? trip : null;
    }

    public static boolean reserves(Train train) {
        return activeTrip(train) != null;
    }

    public static boolean dispatch(ServerPlayer player, Train train, NavigationStations.Station pickup,
                                   GlobalPos target, GlobalPos destinationSign, Component name, Plan approach,
                                   boolean administrator) {
        if (train == null || train.invalid || busy(player, train.id) || approach == null
            || train.navigation.destination != null || TrainActivity.hasDriver(train)
            || TemporaryTrains.hasPassengers(train) && TemporaryTrains.playerTrain(player) != train) return false;
        var data = TemporaryTrains.data(train);
        var journey = data.skyrail$journey();
        if (journey != null && journey.phase() == Phase.APPROACH) return false;
        var trip = new Trip(null, target, name, train, "pickup",
            player.server.overworld().getGameTime() + 20 * 180);
        trip.pickup = pickup;
        trip.destinationSign = destinationSign;
        trip.administrator = administrator;
        trip.claimant = data.skyrail$claimant();
        trip.plan = approach;
        trip.wasPaused = train.runtime.paused;
        if (approach.alreadyThere()) {
            if (Math.abs(train.speed) > 0.01 || !approach.arrive(train)) return false;
            train.runtime.paused = true;
            DriverCruise.end(train);
            data.skyrail$journey(null);
            Create.RAILWAYS.markTracksDirty();
            finish(player, trip, "boarding");
        } else if (!start(train, approach)) {
            return false;
        }
        register(player, trip);
        return true;
    }

    static boolean passingPair(Trip trip, Train other) {
        return trip != null && trip.passing != null && !trip.passing.parked
            && trip.passing.peer == other && other.navigation.destination == trip.passing.through;
    }

    static boolean heldForPassing(Train train) {
        for (var run : COLLECTIONS.values()) {
            if (run.trip.available() && holds(run.trip.passing, train)) return true;
        }
        for (var trip : TRIPS.values()) {
            if (trip.available() && holds(trip.passing, train)) return true;
        }
        return false;
    }

    private static boolean holds(PassingMove move, Train train) {
        return move != null && !move.parked && move.peer == train && train.navigation.destination == move.through;
    }

    private static void release(Train train, Trip trip) {
        if (trip.passing != null) {
            if (train != null && train.navigation.destination == trip.passing.retreat.destination) {
                SignalControl.cancelNavigation(train);
                CallJourney.drive(train, 0);
            }
            trip.passing = null;
        }
        if (train == null || trip.pickup == null && !trip.phase.equals("pickup") && !trip.remoteCall) return;
        if (train.navigation.destination == trip.plan.destination) {
            SignalControl.cancelNavigation(train);
            CallJourney.drive(train, 0);
        }
        train.runtime.paused = trip.wasPaused;
        Create.RAILWAYS.markTracksDirty();
    }

    static boolean reroute(Train train, Vec3 blocked, java.util.Set<UUID> blockedGroups) {
        var trip = activeTrip(train);
        boolean interlocked = !blockedGroups.isEmpty();
        if (trip == null || trip.passing != null || heldForPassing(train) || trip.plan == null
            || train.derailed || TrainActivity.hasDriver(train)
            || (!interlocked && train.navigation.waitingForSignal != null) || train.navigation.destination != trip.plan.destination
            || !trip.plan.destination.isOn(train.graph)) return false;
        var old = trip.plan;
        boolean forward = !train.navigation.destinationBehindTrain;
        var path = old.destination.detour(train, forward, blocked, blockedGroups);
        if (path == null) return false;
        var geometry = route(old.destination, path, CallJourney.front(train, forward ? 1 : -1));
        if (geometry.length == 0) return false;
        var points = new ArrayList<Vec3>();
        for (var curve : TrackGeometry.decode(geometry)) {
            points.clear();
            curve.sample(0.15, points::add);
            for (int i = 1; i < points.size(); i++) {
                var from = points.get(i - 1);
                var delta = points.get(i).subtract(from);
                double t = blocked.subtract(from).dot(delta) / Math.max(1e-9, delta.lengthSqr());
                if (from.add(delta.scale(Math.clamp(t, 0, 1))).distanceToSqr(blocked) <= 6.25) return false;
            }
        }
        // Same destination instance: Create replaces the path in place without cancelling the trip.
        if (old.destination.withEdgePoint(() -> train.navigation.startNavigation(path)) < 0) return false;
        trip.plan = new Plan(old.destination, path, geometry, old.station, old.arrivalEnd);
        RailTraffic.register(train, trip.plan);
        Create.RAILWAYS.markTracksDirty();
        return true;
    }

    private static boolean start(Train train, Plan plan) {
        if (plan == null || !plan.destination.isOn(train.graph) || plan.alreadyThere()
            || train.navigation.destination != null || TrainActivity.hasDriver(train)) return false;
        boolean paused = train.runtime.paused;
        train.runtime.paused = true;
        if (plan.destination.startAutomatic(train, plan.path) < 0) {
            train.runtime.paused = paused;
            return false;
        }
        RailTraffic.register(train, plan);
        DriverCruise.end(train);
        TemporaryTrains.data(train).skyrail$journey(null);
        Create.RAILWAYS.markTracksDirty();
        return true;
    }

    public static void waitForTrain(ServerPlayer player, GlobalPos origin, GlobalPos target, GlobalPos destinationSign, Component name, Plan preview) {
        waitForTrain(player, origin, target, destinationSign, name, preview, false);
    }

    public static void waitForTrain(ServerPlayer player, GlobalPos origin, GlobalPos target,
                                    GlobalPos destinationSign, Component name, Plan preview, boolean administrator) {
        long now = player.server.overworld().getGameTime();
        var trip = new Trip(origin, target, name, null, "preparing", now + 20 * 180);
        trip.plan = preview;
        trip.administrator = administrator;
        trip.destinationSign = destinationSign;
        register(player, trip);
    }

    public static boolean authorizedCall(ServerPlayer player, GlobalPos station) {
        var trip = get(player, station, null);
        return trip == null || !trip.phase.equals("preparing") || !trip.administrator || player.hasPermissions(2);
    }

    public static boolean holdForBoarding(Train train) {
        if (train.owner == null) return false;
        Trip trip = TRIPS.get(train.owner);
        return trip != null && trip.origin != null && trip.origin.equals(TemporaryTrains.data(train).skyrail$station())
            && (trip.train == null ? !TemporaryTrains.navigationPending(trip.origin, train.owner) : train == trip.instance)
            && (trip.phase.equals("boarding") || trip.phase.equals("preparing"));
    }

    public static void tick(MinecraftServer server, long now) {
        tickCollections(server, now);
        var iterator = TRIPS.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            var trip = entry.getValue();
            if (!trip.active()) {
                if (--trip.resultTicks <= 0) iterator.remove();
                continue;
            }
            var player = server.getPlayerList().getPlayer(entry.getKey());
            var train = trip.currentTrain();
            if (trip.train != null && train == null) {
                release(null, trip);
                finish(player, trip, "interrupted");
                continue;
            }
            if (train != null && trip.deadline != Long.MAX_VALUE
                && (trip.passing != null || heldForPassing(train) || RailTraffic.waiting(train)
                    || SignalControl.pauseTimeout(train))) trip.deadline++;
            if (trip.signalTimeout(train)) {
                release(train, trip);
                trip.failure = Component.translatable("skyrail_on_call.signal_timeout");
                finish(null, trip, "interrupted");
                if (player != null) player.displayClientMessage(trip.failure, true);
                continue;
            }
            if (trip.approachingPickup()) {
                tickPickup(server, player, trip, now);
                if (trip.passing != null) trip.passing.tick(train, trip, now);
                continue;
            }
            if (player == null && !trip.phase.equals("travel")) {
                cancelCall(server, entry.getKey(), trip);
                iterator.remove();
                invalidateIndexes(trip);
                continue;
            }
            if (trip.phase.equals("travel")) {
                if (trip.followingPlan(train)) {
                    if (trip.passing != null) trip.passing.tick(train, trip, now);
                } else {
                    release(train, trip);
                    finish(player, trip, "interrupted");
                }
                continue;
            }
            if (trip.train == null && trip.origin != null && TemporaryTrains.navigationPending(trip.origin, entry.getKey())) {
                trip.deadline++;
                continue;
            }
            if (now > trip.deadline || trip.administrator && !player.hasPermissions(2)) {
                cancelCall(server, entry.getKey(), trip);
                finish(player, trip, "interrupted");
                continue;
            }
            if (train == null) {
                if (trip.train != null || trip.origin == null) {
                    finish(player, trip, "interrupted");
                    continue;
                }
                var level = server.getLevel(trip.origin.dimension());
                train = level == null ? null : TemporaryTrains.find(level, trip.origin.pos());
                if (train == null || !entry.getKey().equals(train.owner)) {
                    finish(player, trip, "interrupted");
                    continue;
                }
                trip.bind(train);
                invalidateIndexes(trip);
            }
            if (!entry.getKey().equals(train.owner) || TrainIdentity.of(train) != TrainIdentity.TEMPORARY) {
                finish(player, trip, "interrupted");
                continue;
            }
            if (collecting(train)) continue;
            var journey = TemporaryTrains.data(train).skyrail$journey();
            if (journey == null) {
                finish(player, trip, "interrupted");
            } else if (journey.phase() == Phase.WAITING) {
                if (!trip.phase.equals("boarding")) finish(player, trip, "boarding");
                if (TemporaryTrains.playerTrain(player) == train) {
                    TemporaryTrains.boarded(train);
                    var station = NavigationStations.get(player).get(player, trip.destinationSign);
                    trip.plan = station == null || !station.track().equals(trip.target.pos()) ? null
                        : plan(server, train, trip.target, trip.destinationSign);
                    if (trip.plan != null && trip.plan.alreadyThere()) {
                        finish(player, trip, trip.plan.arrive(train) ? "arrived" : "interrupted");
                    } else {
                        finish(player, trip, start(train, trip.plan) ? "travel" : "no_route");
                    }
                }
            } else if (journey.phase() != Phase.APPROACH) {
                finish(player, trip, "interrupted");
            }
        }
    }

    private static void tickPickup(MinecraftServer server, ServerPlayer player, Trip trip, long now) {
        var train = trip.currentTrain();
        var stations = player == null ? null : NavigationStations.get(player);
        var pickup = stations == null ? null : stations.get(player, trip.pickup.sign());
        var data = train == null ? null : TemporaryTrains.data(train);
        boolean authorized = player != null && data != null && (trip.administrator
            ? player.hasPermissions(2) && (trip.claimant == null ? TemporaryTrains.isTemporary(data)
                : trip.claimant.equals(data.skyrail$claimant()))
            : player.getUUID().equals(data.skyrail$claimant()));
        if (train != null && trip.phase.equals("boarding") && !trip.plan.station.validatePickup(train)) {
            if (trip.pickup.sign().equals(data.skyrail$station())) releaseCall(train);
            release(train, trip);
            finish(player, trip, "interrupted");
            return;
        }
        if (!authorized || pickup == null || !pickup.track().equals(trip.pickup.track()) || now > trip.deadline
            || train.invalid || train.derailed || TrainActivity.hasDriver(train)
            || (trip.phase.equals("pickup") ? !trip.followingPlan(train)
                : train.navigation.destination != null || Math.abs(train.speed) > 0.05)) {
            release(train, trip);
            finish(player, trip, "interrupted");
            return;
        }
        if (!trip.phase.equals("boarding") || TemporaryTrains.playerTrain(player) != train) return;
        var destination = trip.destinationSign == null ? null : stations.get(player, trip.destinationSign);
        var next = trip.destinationSign != null && (destination == null || !destination.track().equals(trip.target.pos()))
            ? null : plan(server, train, trip.target, trip.destinationSign);
        if (next != null && next.alreadyThere()) {
            release(train, trip);
            trip.plan = next;
            finish(player, trip, next.arrive(train) ? "arrived" : "interrupted");
        } else if (start(train, next)) {
            trip.plan = next;
            finish(player, trip, "travel");
        } else {
            release(train, trip);
            finish(player, trip, "no_route");
        }
    }

    public static void arrived(Train train, RemoteTrackDestination destination) {
        var active = activeTrip(train);
        if (active != null && active.passing != null) {
            var move = active.passing;
            if (destination == move.retreat.destination && destination.aligns(train, move.retreat.arrivalEnd)) {
                CallJourney.drive(train, 0);
                move.parked = true;
            }
            return;
        }
        var run = COLLECTIONS.get(train.id);
        if (run != null && run.trip.instance == train && run.trip.plan.destination == destination) {
            var server = run.server;
            if (TrainIdentity.of(train) != TrainIdentity.TEMPORARY || !run.trip.plan.arrive(train)) {
                cancelCollection(train);
                return;
            }
            boardAtStop(train, run, server.overworld().getGameTime());
            var caller = server.getPlayerList().getPlayer(run.caller);
            if (caller != null) caller.displayClientMessage(Component.translatable("skyrail_on_call.called"), true);
            return;
        }
        TRIPS.forEach((id, trip) -> {
            if ((trip.phase.equals("travel") || trip.phase.equals("pickup"))
                && train == trip.instance && trip.plan.destination == destination) {
                var level = train.carriages.getFirst().anyAvailableEntity();
                var player = level == null || level.getServer() == null ? null : level.getServer().getPlayerList().getPlayer(id);
                if (!trip.plan.arrive(train)) {
                    release(train, trip);
                    finish(player, trip, "interrupted");
                    return;
                }
                if (trip.phase.equals("pickup")) {
                    var server = player == null ? null : player.getServer();
                    if (server != null) trip.deadline = server.overworld().getGameTime() + 20 * 120;
                    finish(player, trip, "boarding");
                } else {
                    release(train, trip);
                    finish(player, trip, "arrived");
                }
            }
        });
    }

    public static void cancel(ServerPlayer player, Trip trip) {
        if (trip == null || !trip.active() || !TRIPS.remove(player.getUUID(), trip)) return;
        invalidateIndexes(trip);
        Train train = trip.currentTrain();
        if (train != null
            && trip.phase.equals("travel") && train.navigation.destination == trip.plan.destination) {
            SignalControl.cancelNavigation(train);
            CallJourney.drive(train, 0);
        }
        release(train, trip);
        cancelCall(player.getServer(), player.getUUID(), trip);
        finish(player, trip, "cancelled");
    }

    public static void signalTimeout(MinecraftServer server, UUID caller, GlobalPos origin) {
        if (caller == null) return;
        if (origin != null) dispatchFailed(caller, origin, "signal_timeout");
        var player = server.getPlayerList().getPlayer(caller);
        if (player != null) player.displayClientMessage(Component.translatable("skyrail_on_call.signal_timeout"), true);
    }

    public static void dispatchFailed(UUID caller, GlobalPos origin, String reason) {
        Trip trip = TRIPS.get(caller);
        if (trip != null && origin.equals(trip.origin) && trip.phase.equals("preparing")) {
            trip.failure = Component.translatable("skyrail_on_call." + reason);
            finish(null, trip, "interrupted");
        }
    }

    private static void finish(ServerPlayer player, Trip trip, String phase) {
        trip.phase = phase;
        invalidateIndexes(trip);
        if (player != null) player.displayClientMessage(text(phase), true);
    }

    public static void reset() {
        TRIPS.clear();
        ACTIVE_BY_TRAIN.clear();
        ACTIVE_BY_SIGN.clear();
        indexDirty = false;
        COLLECTIONS.clear();
    }

    private NavigationTrips() {}
}
