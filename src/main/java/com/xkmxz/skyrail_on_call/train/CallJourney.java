package com.xkmxz.skyrail_on_call.train;

import com.simibubi.create.Create;
import com.simibubi.create.content.trains.entity.Train;
import com.simibubi.create.content.trains.entity.TravellingPoint;
import com.simibubi.create.content.trains.graph.TrackGraph;
import com.simibubi.create.content.trains.signal.SignalBoundary;
import com.xkmxz.skyrail_on_call.config.Config;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;

public final class CallJourney {
    private static final double EPSILON = 0.001;
    private static final double APPROACH_SPEED = 0.25;
    private static final double MIN_LOOK_AHEAD = 10;
    private static final double MAX_LOOK_AHEAD = 256;
    private static final double SCOUT_STEP = 0.5;
    private static final double MIN_ACCELERATION = 0.001;
    private static final int APPROACH_TIMEOUT = 20 * 120;

    private enum Phase { APPROACH, WAITING, BOARDING, CRUISE, MANUAL, EMPTY }

    private record TrackAhead(double clearDistance, double distanceToCurve) {}

    private final BlockPos stop;
    private final Direction axis;
    private final int direction;
    private Phase phase = Phase.APPROACH;
    private long phaseSince;
    private boolean carriedPassenger;

    CallJourney(BlockPos stop, Direction axis, int direction, long now) {
        this.stop = stop;
        this.axis = axis;
        this.direction = direction;
        this.phaseSince = now;
    }

    static boolean connects(ServerLevel level, TrainPlacement start, TrainPlacement stop, int distance) {
        if (start.graph() != stop.graph() || start.forward() != stop.forward()) {
            return false;
        }
        TrackGraph graph = start.graph();
        var point = copy(start.wheels().getFirst());
        Vec3 initial = point.getPosition(graph);
        Vec3 axis = Vec3.atLowerCornerOf(stop.forward().getNormal());
        for (int step = 1; step <= Math.abs(distance); step++) {
            if (!advance(graph, point, Integer.signum(distance), null)) {
                return false;
            }
            Vec3 position = point.getPosition(graph);
            if (position.distanceToSqr(initial.add(axis.scale(step * Integer.signum(distance)))) > EPSILON
                || !level.hasChunkAt(BlockPos.containing(position))) {
                return false;
            }
        }
        return point.getPosition(graph).distanceToSqr(stop.wheels().getFirst().getPosition(graph)) <= EPSILON;
    }

    boolean tick(MinecraftServer server, Train train, TemporaryTrain data, boolean occupied, long now, long timeout) {
        if (occupied && !carriedPassenger) {
            carriedPassenger = true;
            Create.RAILWAYS.markTracksDirty();
        }
        boolean controlling = hasDriver(train);
        if (carriedPassenger && !occupied && phase != Phase.EMPTY) {
            change(Phase.EMPTY, now);
        } else if (controlling && (occupied || !carriedPassenger)) {
            change(Phase.MANUAL, now);
        }

        boolean mayExpire = false;
        switch (phase) {
            case APPROACH -> {
                ServerLevel level = server.getLevel(data.skyrail$station().dimension());
                if (level == null || train.graph == null || train.derailed || now - phaseSince >= APPROACH_TIMEOUT) {
                    drive(train, 0);
                    change(Phase.EMPTY, now);
                } else {
                    double remaining = distanceToStop(train);
                    if (remaining <= EPSILON) {
                        drive(train, 0);
                        change(occupied ? Phase.CRUISE : Phase.WAITING, now);
                        var caller = server.getPlayerList().getPlayer(train.owner);
                        if (caller != null && caller.serverLevel() == level) {
                            caller.displayClientMessage(net.minecraft.network.chat.Component
                                .translatable("skyrail_on_call.called"), true);
                        }
                    } else {
                        cruise(train, level, remaining, APPROACH_SPEED);
                    }
                }
            }
            case WAITING, EMPTY -> {
                if (occupied) {
                    change(Phase.CRUISE, now);
                } else {
                    mayExpire = train.speed == 0;
                }
                if (train.speed != 0) {
                    drive(train, Math.copySign(Math.max(0, Math.abs(train.speed) - acceleration(train)), train.speed));
                }
            }
            // 兼容更新前在上车等待阶段保存的列车。
            case BOARDING -> change(occupied ? Phase.CRUISE : Phase.WAITING, now);
            case CRUISE -> {
                var front = front(train);
                ServerLevel level = front.node1 == null ? null : server.getLevel(front.node1.getLocation().getDimension());
                if (level != null && train.graph != null && !train.derailed) {
                    cruise(train, level, Double.POSITIVE_INFINITY, Config.maxCruiseSpeed());
                } else {
                    drive(train, 0);
                }
            }
            case MANUAL -> mayExpire = !occupied && !controlling && train.speed == 0;
        }

        long since = data.skyrail$emptySince();
        long next = mayExpire ? (since < 0 || since > now ? now : since) : -1;
        if (since != next) {
            data.skyrail$emptySince(next);
            Create.RAILWAYS.markTracksDirty();
        }
        return mayExpire && now - next >= timeout;
    }

    private double distanceToStop(Train train) {
        var carriage = train.carriages.getFirst();
        Vec3 center = carriage.getLeadingPoint().getPosition(train.graph)
            .add(carriage.leadingBogey().trailing().getPosition(train.graph)).scale(0.5);
        return (Vec3.atBottomCenterOf(stop).subtract(center))
            .dot(Vec3.atLowerCornerOf(axis.getNormal())) * direction;
    }

    private void cruise(Train train, ServerLevel level, double remaining, double speedLimit) {
        double acceleration = acceleration(train);
        double nextSpeed = Math.min(speedLimit, Math.abs(train.speed) + acceleration);
        double lookAhead = Math.clamp(nextSpeed * nextSpeed / (2 * acceleration) + nextSpeed + SCOUT_STEP,
            MIN_LOOK_AHEAD, MAX_LOOK_AHEAD);
        TrackAhead ahead = scanTrack(train, level, lookAhead);
        double available = Math.min(remaining, ahead.clearDistance());
        double target = Math.min(speedLimit, Math.min(available, brakingLimit(acceleration, available, 0)));
        if (ahead.distanceToCurve() < Double.POSITIVE_INFINITY) {
            double turnSpeed = Math.min(speedLimit, train.maxTurnSpeed());
            target = Math.min(target, brakingLimit(acceleration, ahead.distanceToCurve(), turnSpeed));
        }
        drive(train, direction * Math.min(nextSpeed, target));
    }

    private static double acceleration(Train train) {
        return Math.max(MIN_ACCELERATION, train.acceleration());
    }

    private static double brakingLimit(double acceleration, double distance, double endSpeed) {
        // 预留本刻位移，并允许到达弯道时保持允许的过弯速度。
        double base = endSpeed + acceleration;
        return Math.sqrt(base * base + 2 * acceleration * distance) - acceleration;
    }

    private TrackAhead scanTrack(Train train, ServerLevel level, double lookAhead) {
        TravellingPoint front = front(train);
        if (front.edge == null || front.edge.isInterDimensional()) {
            return new TrackAhead(0, Double.POSITIVE_INFINITY);
        }
        TravellingPoint scout = copy(front);
        TravellingPoint rear = direction > 0 ? train.carriages.getLast().getTrailingPoint()
            : train.carriages.getFirst().getLeadingPoint();
        double curve = front.edge.isTurn() || (rear.edge != null && rear.edge.isTurn())
            ? 0 : Double.POSITIVE_INFINITY;
        double clear = 0;
        while (clear < lookAhead) {
            Vec3 from = scout.getPosition(train.graph);
            if (!advance(train.graph, scout, direction * SCOUT_STEP, train)) {
                break;
            }
            Vec3 to = scout.getPosition(train.graph);
            if (!level.hasChunkAt(BlockPos.containing(to))
                || !level.getWorldBorder().isWithinBounds(BlockPos.containing(to))
                || train.findCollidingTrain(level, from, to, level.dimension()) != null) {
                break;
            }
            if (scout.edge.isTurn()) {
                curve = Math.min(curve, clear);
            }
            clear += SCOUT_STEP;
        }
        return new TrackAhead(clear, curve);
    }

    private TravellingPoint front(Train train) {
        return direction > 0 ? train.carriages.getFirst().getLeadingPoint()
            : train.carriages.getLast().getTrailingPoint();
    }

    private static TravellingPoint copy(TravellingPoint point) {
        return new TravellingPoint(point.node1, point.node2, point.edge, point.position, point.upsideDown);
    }

    private static boolean advance(TrackGraph graph, TravellingPoint scout, double distance, Train train) {
        boolean[] junction = {false};
        double travelled = scout.travel(graph, distance, (trackGraph, options) -> {
            // Create 仅在存在多个分支时调用选择器，自动驾驶在此停车。
            junction[0] = true;
            return options.getSecond().getFirst();
        }, (offset, edgePoint) -> {
            if (train == null || !(edgePoint.getFirst() instanceof SignalBoundary signal)) {
                return false;
            }
            var toward = edgePoint.getSecond().getSecond();
            var group = Create.RAILWAYS.signalEdgeGroups.get(signal.getGroup(toward));
            return !signal.canNavigateVia(toward) || signal.isForcedRed(toward)
                || group == null || group.isOccupiedUnless(train);
        }, scout.ignoreTurns(), portal -> true);
        return !junction[0] && !scout.blocked && Math.abs(travelled - distance) <= EPSILON;
    }

    private static void drive(Train train, double speed) {
        train.speed = speed;
        train.targetSpeed = speed;
        train.manualTick = true;
        train.manualSteer = TravellingPoint.SteerDirection.NONE;
    }

    private static boolean hasDriver(Train train) {
        for (var carriage : train.carriages) {
            var entity = carriage.anyAvailableEntity();
            if (entity != null && entity.getControllingPlayer().isPresent()) {
                return true;
            }
        }
        return false;
    }

    private void change(Phase next, long now) {
        if (next != phase) {
            phase = next;
            phaseSince = now;
            Create.RAILWAYS.markTracksDirty();
        }
    }

    public CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        tag.putLong("Stop", stop.asLong());
        tag.putString("Axis", axis.getName());
        tag.putInt("Direction", direction);
        tag.putString("Phase", phase.name());
        tag.putLong("PhaseSince", phaseSince);
        tag.putBoolean("CarriedPassenger", carriedPassenger);
        return tag;
    }

    public static CallJourney load(CompoundTag tag) {
        Direction axis = Direction.byName(tag.getString("Axis"));
        int direction = tag.getInt("Direction");
        if ((axis != Direction.EAST && axis != Direction.SOUTH) || Math.abs(direction) != 1) {
            return null;
        }
        CallJourney journey = new CallJourney(BlockPos.of(tag.getLong("Stop")), axis, direction, tag.getLong("PhaseSince"));
        try {
            journey.phase = Phase.valueOf(tag.getString("Phase"));
        } catch (IllegalArgumentException ignored) {
            journey.phase = Phase.EMPTY;
        }
        journey.carriedPassenger = tag.getBoolean("CarriedPassenger");
        return journey;
    }
}
