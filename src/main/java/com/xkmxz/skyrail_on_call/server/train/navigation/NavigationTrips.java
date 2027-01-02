package com.xkmxz.skyrail_on_call.server.train.navigation;

import static com.xkmxz.skyrail_on_call.server.train.lifecycle.LoadedChunks.hasLoadedChunk;

import com.simibubi.create.Create;
import com.simibubi.create.content.trains.entity.Carriage;
import com.simibubi.create.content.trains.entity.CarriageBogey;
import com.simibubi.create.content.trains.entity.CarriageContraption;
import com.simibubi.create.content.trains.entity.Train;
import com.simibubi.create.content.trains.entity.TravellingPoint;
import com.simibubi.create.content.trains.graph.DimensionPalette;
import com.simibubi.create.content.trains.graph.DiscoveredPath;
import com.simibubi.create.content.trains.graph.TrackEdge;
import com.xkmxz.skyrail_on_call.config.Config;
import com.xkmxz.skyrail_on_call.mixin.create.CarriageAccess;
import com.xkmxz.skyrail_on_call.server.callsign.NavigationStations;
import com.xkmxz.skyrail_on_call.server.callsign.StationBindings;
import com.xkmxz.skyrail_on_call.server.train.component.NavigationComponents;
import com.xkmxz.skyrail_on_call.server.train.driving.DriverCruise;
import com.xkmxz.skyrail_on_call.server.train.journey.CallJourney;
import com.xkmxz.skyrail_on_call.server.train.journey.StationStops;
import com.xkmxz.skyrail_on_call.server.train.lifecycle.TemporaryTrains;
import com.xkmxz.skyrail_on_call.server.train.lifecycle.TrainPlacement;
import com.xkmxz.skyrail_on_call.server.train.motion.ConstraintSource;
import com.xkmxz.skyrail_on_call.server.train.motion.MotionResolver;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainActivity;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainIdentity;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainPhase;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainChange;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainRuntime;
import com.xkmxz.skyrail_on_call.server.train.signal.SignalControl;
import com.xkmxz.skyrail_on_call.server.train.traffic.PassingMove;
import com.xkmxz.skyrail_on_call.server.train.traffic.RailTraffic;
import com.xkmxz.skyrail_on_call.train.TrackGeometry;
import com.xkmxz.skyrail_on_call.train.state.JourneyState.Phase;
import com.xkmxz.skyrail_on_call.train.state.JourneyState;
import com.xkmxz.skyrail_on_call.train.state.StationOccupancy;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import net.createmod.catnip.data.Couple;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

public final class NavigationTrips {
    private static NavigationComponents navigation() {
        return TrainRuntime.components().navigation;
    }

    public record Match(Train train, Plan approach, Plan onward) {}

    public static boolean collecting(Train train) {
        var run = navigation().collections().get(train.id);
        return run != null && run.trip().instance == train;
    }

    public static int pickupCount() {
        return navigation().collections().size();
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
        var run = new CollectionRun(caller, waiting, trip);
        navigation().collect(train.id, run);
        TrainRuntime.changed(train, TrainChange.NAVIGATION);
        double span = RailTraffic.span(train);
        double offset = approach.arrivalEnd < 0 ? span : 0;
        var occupancy = new StationOccupancy(offset - span - 4, offset + 4, stop);
        TemporaryTrains.bindCall(train, caller, sign, occupancy);
        if (approach.alreadyThere()) boardAtStop(train, run, now);
        return true;
    }

    private static void boardAtStop(Train train, CollectionRun run, long now) {
        navigation().finishCollection(train.id, run);
        train.runtime.paused = run.trip().wasPaused;
        MotionResolver.park(train, ConstraintSource.JOURNEY);
        var waiting = run.waiting();
        waiting.enterPhase(Phase.WAITING, now);
        StationStops.of(train).leaveOrigin(run.trip().plan.end(), waiting.direction());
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
        var run = collecting(train) ? navigation().cancelCollection(train.id) : null;
        if (run != null) release(train, run.trip());
        releaseCall(train);
    }

    public static void releaseCall(Train train) {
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

    private static void tickCollections(MinecraftServer server, long now, NavigationComponents state) {
        for (var run : state.collectionSnapshot()) {
            var trip = run.trip();
            var train = trip.currentTrain();
            if (train == null) {
                state.finishCollection(trip.train, run);
                continue;
            }
            if (trip.signalTimeout(train)) {
                cancelCollection(train);
                signalTimeout(server, run.caller(), trip.origin);
                continue;
            }
            var player = server.getPlayerList().getPlayer(run.caller());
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
        Trip trip = navigation().trips().get(player.getUUID());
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
        return navigation().atSign(sign);
    }

    public static boolean busy(ServerPlayer player, UUID train) {
        var own = registryTrip(player);
        return own != null && own.active() && own.available() || train != null && navigation().activeByTrain(train) != null;
    }

    private static void register(ServerPlayer player, Trip trip) {
        var previous = navigation().register(player.getUUID(), trip);
        if (previous != null) TrainRuntime.changed(previous.instance, TrainChange.NAVIGATION);
        invalidateIndexes(trip);
    }

    private static void invalidateIndexes(Trip trip) {
        navigation().invalidate();
        TrainRuntime.changed(trip.instance, TrainChange.NAVIGATION);
    }

    public record Plan(RemoteTrackDestination destination, DiscoveredPath path, long[] geometry,
                       RemoteTrackDestination station, int arrivalEnd) {
        public Vec3 end() { return station.location; }

        public boolean arrive(Train train) {
            return station.aligns(train, arrivalEnd) && station.dock(train, arrivalEnd);
        }

        public boolean alreadyThere() { return path.distance == 0; }
    }

    static long[] route(RemoteTrackDestination destination, DiscoveredPath path, TravellingPoint front) {
        return TrainRuntime.geometry().resolve(destination, path, front);
    }

    static long[] buildGeometry(RemoteTrackDestination destination, DiscoveredPath path, TravellingPoint front) {
        return buildGeometry(destination, path, front, null);
    }

    static long[] buildGeometry(RemoteTrackDestination destination, DiscoveredPath path, TravellingPoint front,
                                RouteGeometryCache.Trace trace) {
        var graph = destination.graph;
        boolean backwards = path.distance < 0;
        TrackEdge edge = backwards ? graph.getConnectionsFrom(front.node2).get(front.node1) : front.edge;
        if (edge == null || edge.getLength() <= 0) return new long[0];
        double from = backwards ? edge.getLength() - front.position : front.position;
        int branch = 0;
        var visited = new HashSet<TrackEdge>();
        var edges = new ArrayList<TrackEdge>();
        double initial = from;
        while (edge != null && !edge.isInterDimensional() && edge.getLength() > 0 && visited.add(edge)) {
            double length = edge.getLength();
            boolean last = edge == destination.edge && branch == path.path.size()
                && destination.getLocationOn(edge) >= from - 1e-6;
            edges.add(edge);
            if (edges.size() > 8192) return new long[0];
            if (last) {
                if (trace != null) {
                    var restored = trace.restore(edges);
                    if (restored != null) return restored;
                }
                var curves = new ArrayList<TrackGeometry>(edges.size());
                for (var part : edges) {
                    double begin = part == edges.getFirst() ? initial / part.getLength() : 0;
                    double end = part == edge ? destination.getLocationOn(edge) / length : 1;
                    curves.add(TrackGeometry.of(graph, part, Math.clamp(begin, 0, 1), Math.clamp(end, 0, 1)));
                }
                var encoded = TrackGeometry.encode(curves);
                if (trace != null) trace.save(encoded);
                return encoded;
            }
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
        boolean canReverse = train.doubleEnded;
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
            TrainRuntime.timings().previews.candidates(1);
            int parkedEnd = station.aligns(train, 1) ? 1 : canReverse && station.aligns(train, -1) ? -1 : 0;
            if (train.speed == 0 && parkedEnd != 0) {
                return new Plan(station, new DiscoveredPath(0, 0, new ArrayList<>(), station),
                    new long[0], station, parkedEnd);
            }
            var forward = search(train, station, station, true, 1);
            var backward = canReverse ? search(train, station, station, false, -1) : null;
            return complete(train, preferred(train, forward, backward));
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
            candidates = RegistryTrainControls.nearbyTargets(train, target.dimension(), point, exact ? 0.26 : 1024);
        }
        // 统计构造出的有向候选，包含距离筛选和提前命中前的全部候选。
        TrainRuntime.timings().previews.candidates(candidates.size());
        double[] span = {0};
        train.forEachTravellingPointBackwards((wheel, spacing) -> span[0] += spacing);
        Candidate best = null;
        for (var station : candidates) {
            int parkedEnd = station.aligns(train, 1) ? 1 : canReverse && rearCab && station.aligns(train, -1) ? -1 : 0;
            if (parkedEnd != 0 && Math.abs(train.speed) <= 0.01) {
                return new Plan(station, new DiscoveredPath(0, 0, new ArrayList<>(), station),
                    new long[0], station, parkedEnd);
            }
            var forward = search(train, station, station, true, 1);
            var reverseStop = !rearCab && span[0] > 0 ? station.offsetAlongTrack(span[0]) : station;
            var backward = !canReverse || reverseStop == null ? null
                : search(train, station, reverseStop, false, rearCab ? -1 : 1);
            var candidate = preferred(train, forward, backward);
            if (exact && canReverse && rearCab && Math.abs(train.speed) <= 0.01 && span[0] > 0
                && station.location.distanceToSqr(front.getPosition(train.graph)) <= Math.pow(span[0] + 1, 2)) {
                // 站点在车身下方时，让行进端越过站点一个轮距跨度，另一端正好停在站点。
                var beyond = station.offsetAlongTrack(span[0]);
                if (beyond != null) {
                    for (int direction : new int[]{1, -1}) {
                        var adjustment = search(train, station, beyond, direction > 0, -direction);
                        if (adjustment != null && Math.abs(adjustment.path.distance) <= span[0]) {
                            candidate = shorter(candidate, adjustment);
                        }
                    }
                }
            }
            if (!bound && candidate != null) return complete(train, candidate);
            best = shorter(best, candidate);
        }
        return complete(train, best);
    }

    // 候选比较只需要距离。选定方向与停车点后再遍历轨道生成几何。
    private record Candidate(RemoteTrackDestination stop, DiscoveredPath path,
                             RemoteTrackDestination station, int arrivalEnd, boolean forward) {}

    private static Candidate shorter(Candidate first, Candidate second) {
        if (first == null) return second;
        return second == null || Math.abs(first.path.distance) <= Math.abs(second.path.distance) ? first : second;
    }

    private static Candidate preferred(Train train, Candidate forward, Candidate backward) {
        boolean reversing = train.speed < 0 || train.speed == 0 && train.currentlyBackwards;
        return reversing ? shorter(backward, forward) : shorter(forward, backward);
    }

    public static Plan planFromEnd(Train train, RemoteTrackDestination station, RemoteTrackDestination stop,
                                    boolean forward, int arrivalEnd) {
        return complete(train, search(train, station, stop, forward, arrivalEnd));
    }

    private static Candidate search(Train train, RemoteTrackDestination station, RemoteTrackDestination stop,
                                    boolean forward, int arrivalEnd) {
        var path = stop.findPath(train, forward);
        if (path == null || path.distance == 0) return null;
        return new Candidate(stop, path, station, arrivalEnd, forward);
    }

    private static Plan complete(Train train, Candidate candidate) {
        if (candidate == null) return null;
        var timings = TrainRuntime.timings().previews;
        long start = timings.beginGeometry();
        long[] geometry;
        try {
            geometry = route(candidate.stop, candidate.path, CallJourney.front(train, candidate.forward ? 1 : -1));
        } finally {
            timings.endGeometry(start);
        }
        return new Plan(candidate.stop, candidate.path, geometry, candidate.station, candidate.arrivalEnd);
    }

    static boolean hasRearCab(Train train) {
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
        return navigation().trips().get(player.getUUID());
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
        var trip = navigation().activeByTrain(train.id);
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

    public static boolean passingPair(Trip trip, Train other) {
        return trip != null && holds(trip.passing, other);
    }

    public static boolean heldForPassing(Train train) {
        for (var run : navigation().collections().values()) {
            if (run.trip().available() && holds(run.trip().passing, train)) return true;
        }
        for (var trip : navigation().trips().values()) {
            if (trip.available() && holds(trip.passing, train)) return true;
        }
        return false;
    }

    private static boolean holds(PassingMove move, Train train) {
        return move != null && move.holds(train);
    }

    private static void release(Train train, Trip trip) {
        if (trip.passing != null) {
            if (train != null && train.navigation.destination == trip.passing.retreat.destination) {
                SignalControl.cancelNavigation(train);
                MotionResolver.park(train, ConstraintSource.PASSING);
            }
            trip.passing = null;
        }
        if (train == null || trip.pickup == null && !trip.phase.equals("pickup") && !trip.remoteCall) return;
        if (train.navigation.destination == trip.plan.destination) {
            SignalControl.cancelNavigation(train);
            MotionResolver.park(train, ConstraintSource.NAVIGATION);
        }
        train.runtime.paused = trip.wasPaused;
        Create.RAILWAYS.markTracksDirty();
    }

    public static boolean reroute(Train train, Vec3 blocked, java.util.Set<UUID> blockedGroups) {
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
        if (blocked != null && crossesObstacle(geometry, blocked)) return false;
        // Same destination instance: Create replaces the path in place without cancelling the trip.
        if (old.destination.withEdgePoint(() -> train.navigation.startNavigation(path)) < 0) return false;
        trip.plan = new Plan(old.destination, path, geometry, old.station, old.arrivalEnd);
        RailTraffic.register(train, trip.plan);
        Create.RAILWAYS.markTracksDirty();
        return true;
    }

    private static boolean crossesObstacle(long[] geometry, Vec3 blocked) {
        var points = new ArrayList<Vec3>();
        for (var curve : TrackGeometry.decode(geometry)) {
            points.clear();
            curve.sample(0.15, points::add);
            for (int i = 1; i < points.size(); i++) {
                var from = points.get(i - 1);
                var delta = points.get(i).subtract(from);
                double t = blocked.subtract(from).dot(delta) / Math.max(1e-9, delta.lengthSqr());
                if (from.add(delta.scale(Math.clamp(t, 0, 1))).distanceToSqr(blocked) <= 6.25) return true;
            }
        }
        return false;
    }

    private static boolean start(Train train, Plan plan) {
        if (plan == null || !plan.destination.isOn(train.graph) || plan.alreadyThere()
            || plan.path.distance < 0 && !train.doubleEnded
            || train.navigation.destination != null || TrainActivity.hasDriver(train)) return false;
        boolean paused = train.runtime.paused;
        var origin = plan.path.distance < 0 ? train.getCurrentStation() : null;
        train.runtime.paused = true;
        if (plan.destination.startAutomatic(train, plan.path) < 0) {
            train.runtime.paused = paused;
            return false;
        }
        RailTraffic.register(train, plan);
        DriverCruise.end(train);
        if (origin != null) {
            var anchor = TrainPlacement.platformAnchor(train.graph, origin);
            if (anchor != null) StationStops.of(train).leaveOrigin(anchor.point().getPosition(train.graph), -1);
        }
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
        Trip trip = navigation().trips().get(train.owner);
        return trip != null && trip.origin != null && trip.origin.equals(TemporaryTrains.data(train).skyrail$station())
            && (trip.train == null ? !TemporaryTrains.navigationPending(trip.origin, train.owner) : train == trip.instance)
            && (trip.phase.equals("boarding") || trip.phase.equals("preparing"));
    }

    public static void tick(MinecraftServer server, long now, NavigationComponents state) {
        TrainRuntime.expect(TrainPhase.NAVIGATION);
        tickCollections(server, now, state);
        for (var entry : state.tripSnapshot()) {
            var trip = entry.getValue();
            if (!trip.active()) {
                if (--trip.resultTicks <= 0) state.remove(entry.getKey(), trip);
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
                state.remove(entry.getKey(), trip);
                invalidateIndexes(trip);
                continue;
            }
            if (trip.phase.equals("travel")) {
                if (trip.followingPlan(train)) {
                    if (trip.passing != null) trip.passing.tick(train, trip, now);
                } else {
                    // Create 到站时会清空目标。即使没有收到到站回调，也要复核原车的实际停靠位置。
                    finishTravel(player, trip, train);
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
        if (train != null && trip.phase.equals("boarding") && !trip.plan.station.validatePickup(train, trip.plan.arrivalEnd)) {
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

    private static void finishTravel(ServerPlayer player, Trip trip, Train train) {
        boolean arrived = train != null && trip.passing == null && TrainActivity.onTrack(train)
            && train.navigation.destination == null && train.speed == 0 && trip.plan.arrive(train);
        release(train, trip);
        finish(player, trip, arrived ? "arrived" : "interrupted");
    }

    public static void arrived(MinecraftServer server, Train train, RemoteTrackDestination destination) {
        var active = activeTrip(train);
        if (active != null && active.passing != null) {
            var move = active.passing;
            if (destination == move.retreat.destination && destination.aligns(train, move.retreat.arrivalEnd)) {
                move.park(train);
            }
            return;
        }
        var run = navigation().collections().get(train.id);
        if (run != null && run.trip().instance == train && run.trip().plan.destination == destination) {
            if (TrainIdentity.of(train) != TrainIdentity.TEMPORARY || !run.trip().plan.arrive(train)) {
                cancelCollection(train);
                return;
            }
            boardAtStop(train, run, server.overworld().getGameTime());
            var caller = server.getPlayerList().getPlayer(run.caller());
            if (caller != null) caller.displayClientMessage(Component.translatable("skyrail_on_call.called"), true);
            return;
        }
        navigation().trips().forEach((id, trip) -> {
            if ((trip.phase.equals("travel") || trip.phase.equals("pickup"))
                && train == trip.instance && trip.plan.destination == destination) {
                // 玩家下车后，目的地附近可能没有加载任何车厢实体。
                var player = server.getPlayerList().getPlayer(id);
                if (trip.phase.equals("travel")) {
                    finishTravel(player, trip, train);
                } else if (!trip.plan.arrive(train)) {
                    release(train, trip);
                    finish(player, trip, "interrupted");
                } else {
                    trip.deadline = server.overworld().getGameTime() + 20 * 120;
                    finish(player, trip, "boarding");
                }
            }
        });
    }

    public static void cancel(ServerPlayer player, Trip trip) {
        if (trip == null || !trip.active() || !navigation().remove(player.getUUID(), trip)) return;
        invalidateIndexes(trip);
        Train train = trip.currentTrain();
        if (train != null
            && trip.phase.equals("travel") && train.navigation.destination == trip.plan.destination) {
            SignalControl.cancelNavigation(train);
            MotionResolver.park(train, ConstraintSource.NAVIGATION);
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
        Trip trip = navigation().trips().get(caller);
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

    private NavigationTrips() {}
}
