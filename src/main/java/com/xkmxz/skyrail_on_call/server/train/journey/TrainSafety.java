package com.xkmxz.skyrail_on_call.server.train.journey;

import static com.xkmxz.skyrail_on_call.server.train.runtime.TrainRuntime.components;

import com.simibubi.create.content.trains.entity.Train;
import com.simibubi.create.content.trains.entity.TravellingPoint;
import com.xkmxz.skyrail_on_call.config.Config;
import com.xkmxz.skyrail_on_call.server.train.lifecycle.TemporaryTrains;
import com.xkmxz.skyrail_on_call.train.state.JourneyState.Phase;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.Level;

/** 仅在服务端运行。预判使用车头副本，碰撞兜底使用 Create 实际检测到的列车。 */
public final class TrainSafety {
    private static final int WARNING_DISTANCE = 64;
    private static final double PROBE_STEP = 0.5;
    private static final double MOVEMENT_EPSILON = 1e-6;

    record Contact(Train other, int direction, long lastTick) {}
    record Warning(boolean stopped, long expires) {}

    private TrainSafety() {}

    public static boolean protectedTrain(Train train) {
        if (train.invalid || train.derailed || train.graph == null) return false;
        var data = TemporaryTrains.data(train);
        return data.skyrail$claimant() != null || TemporaryTrains.isTemporary(data) || navigating(train);
    }

    private static boolean navigating(Train train) {
        if (train.navigation.destination != null || NavigationTrips.reserves(train)) return true;
        var journey = TemporaryTrains.data(train).skyrail$journey();
        return journey != null && journey.phase() == Phase.APPROACH;
    }

    // 自动驾驶保持停车，手动接管后允许沿碰撞的反方向退出。
    private static boolean holdContact(Train train) {
        return navigating(train) && !CallJourney.hasDriver(train);
    }

    static boolean held(Train train) {
        return components().contacts.containsKey(train) && Config.interceptCollisions() && protectedTrain(train);
    }

    public static void beforeMovement(Train train, Level level) {
        components().travelLimits.remove(train);
        if (train.invalid || train.derailed || train.graph == null || train.carriages.isEmpty()) return;
        var contact = components().contacts.get(train);
        if (contact != null && Config.interceptCollisions()
            && (holdContact(train) || train.speed * contact.direction > 0)) {
            stop(train);
            return;
        }
        if (!Config.preventCollisions()) return;
        boolean protectedSelf = protectedTrain(train);
        int stop = Config.stopDistance();
        if (train.speed == 0) {
            if (protectedSelf && (distanceAhead(train, 1, stop + PROBE_STEP, false) <= stop + PROBE_STEP
                || distanceAhead(train, -1, stop + PROBE_STEP, false) <= stop + PROBE_STEP)) stop(train);
            return;
        }

        int direction = train.speed > 0 ? 1 : -1;
        double speed = Math.abs(train.speed);
        double acceleration = Math.max(0.001, train.acceleration());
        double braking = speed * speed / (2 * acceleration) + speed;
        int slow = Config.slowDistance();
        double horizon = Math.clamp(braking + stop, WARNING_DISTANCE, 512);
        double distance = distanceAhead(train, direction, horizon, !protectedSelf);
        if (distance > horizon) return;
        double room = distance - stop;
        boolean stopped = room <= PROBE_STEP;
        if (distance <= WARNING_DISTANCE) warn(train, level, stopped);
        if (stopped) {
            stop(train);
            return;
        }
        double limit = Math.min(room, Math.sqrt(acceleration * acceleration + 2 * acceleration * room) - acceleration);
        if (distance <= slow) limit = Math.min(limit, 0.5 * room / (slow - stop));
        components().travelLimits.put(train, direction * limit);
        if (speed > limit) train.speed = direction * limit;
        if (train.targetSpeed * direction > limit) train.targetSpeed = direction * limit;
    }

    private static double distanceAhead(Train train, int direction, double horizon, boolean protectedOnly) {
        return distanceAhead(train, CallJourney.front(train, direction), direction, horizon, protectedOnly, null, horizon);
    }

    private static double distanceAhead(Train train, TravellingPoint front, int direction, double horizon,
                                        boolean protectedOnly, TravellingPoint follow, double movement) {
        if (front.edge == null || front.node1 == null || front.edge.isInterDimensional()) return Double.POSITIVE_INFINITY;
        var obstacles = RailTraffic.bodies(train, front.node1.getLocation().getDimension(), protectedOnly);
        if (!obstacles.withinReach(front.getPosition(train.graph), horizon + 1)) return Double.POSITIVE_INFINITY;
        return scan(train, front, direction, obstacles, horizon, follow, movement);
    }

    private static double scan(Train train, TravellingPoint front, int direction,
                               RailTraffic.Obstacles obstacles, double horizon, TravellingPoint follow, double movement) {
        var probe = new TravellingPoint(front.node1, front.node2, front.edge, front.position, front.upsideDown);
        // 导航探测使用 Create 的路径副本，避免消耗实际行车路径。
        // Create reports false when it has to fall back to the first exit. That exit is relevant
        // to actual movement, but cannot predict which way the reference wheel will go later.
        boolean[] unresolved = follow == null ? null : new boolean[1];
        var selector = follow != null ? probe.follow(follow, found -> unresolved[0] |= !found)
            : train.navigation.destination == null
            ? train.navigation.control(probe) : train.navigation.controlSignalScout();
        var dimension = front.node1.getLocation().getDimension();
        if (obstacles.onTrack(probe.getPosition(train.graph))) return 0;
        for (double at = 0; at < horizon;) {
            boolean lookahead = at >= movement;
            double end = Math.min(at + PROBE_STEP, !lookahead && follow != null ? movement : horizon);
            double step = end - at;
            if (unresolved != null) unresolved[0] = false;
            double travelled = Math.abs(probe.travel(train.graph, direction * step, selector));
            if (lookahead && unresolved != null && unresolved[0]) break;
            if (probe.edge == null || probe.edge.isInterDimensional() || probe.node1 == null
                || probe.node1.getLocation().getDimension() != dimension) break;
            if (obstacles.onTrack(probe.getPosition(train.graph))) return at;
            if (travelled < step - 0.001) break;
            at = end;
        }
        return Double.POSITIVE_INFINITY;
    }

    private static void warn(Train train, Level level, boolean stopped) {
        var server = level.getServer();
        if (server == null) return;
        var previous = components().warnings.get(train);
        if (previous != null && previous.stopped == stopped) return;
        for (var carriage : train.carriages) {
            var entity = carriage.anyAvailableEntity();
            if (entity == null) continue;
            var driver = entity.getControllingPlayer();
            if (driver.isEmpty()) continue;
            var player = server.getPlayerList().getPlayer(driver.get());
            if (player != null) {
                player.displayClientMessage(Component.translatable(stopped
                    ? "skyrail_on_call.safety.stop" : "skyrail_on_call.safety.warn"), true);
                components().warnings.put(train, new Warning(stopped, components().safetyTick + 20));
            }
            return;
        }
    }

    public static boolean intercept(Train train, Train other) {
        if (!Config.interceptCollisions() || !(protectedTrain(train) || protectedTrain(other))) return false;
        contact(train, other);
        contact(other, train);
        return true;
    }

    private static void contact(Train train, Train other) {
        var previous = components().contacts.get(train);
        int direction = Double.compare(train.speed, 0);
        boolean continuing = previous != null && previous.other == other;
        if (continuing) direction = previous.direction;
        components().contacts.put(train, new Contact(other, direction, components().safetyTick));
        // 持续接触时允许驾驶员反向退出，避免每刻重复刹停导致无法脱离。
        if (holdContact(train) || !continuing || train.speed * direction > 0) {
            // Create 已经移动了首节车厢，其余车厢仍需跟随它完成本刻位移。
            train.speed = 0;
            train.targetSpeed = 0;
        }
    }

    private static void stop(Train train) {
        train.speed = 0;
        train.targetSpeed = 0;
        components().brakes.add(train);
    }

    static boolean braking(Train train) {
        return components().brakes.contains(train);
    }

    public static double limitTravel(Train train, double distance) {
        if (braking(train)) return 0;
        var limit = components().travelLimits.get(train);
        return limit != null && distance * limit > 0 && Math.abs(distance) > Math.abs(limit) ? limit : distance;
    }

    public static double limitTravel(Train train, TravellingPoint point, double distance, TravellingPoint follow) {
        distance = limitTravel(train, distance);
        if (distance == 0 || train.invalid || train.derailed || train.graph == null
            || point.edge == null || point.edge.isInterDimensional() || !Config.preventCollisions()) return distance;
        // 车钩及转向架修正可使轮点在零速时挪动、反向移动或超出同向的基础位移。
        int direction = distance > 0 ? 1 : -1;
        int stop = Config.stopDistance();
        double horizon = Math.abs(distance) + stop + PROBE_STEP;
        double length = point.edge.getLength();
        if (distance * train.speed > 0 && Math.abs(distance) <= Math.abs(train.speed) + MOVEMENT_EPSILON
            && length > 0) {
            double end = point.edge.incrementT(point.position / length, direction * horizon);
            if (end > 0 && end < 1) return distance;
        }

        boolean protectedOnly = !protectedTrain(train);
        double ahead = distanceAhead(train, point, direction, horizon, protectedOnly, follow, Math.abs(distance));
        double room = ahead - stop;
        return room <= PROBE_STEP ? 0 : direction * Math.min(Math.abs(distance), room);
    }

    static void finishTick() {
        var safety = components();
        safety.contacts.values().removeIf(contact -> contact.lastTick < safety.safetyTick);
        safety.brakes.clear();
        safety.travelLimits.clear();
        safety.safetyTick++;
        safety.warnings.values().removeIf(warning -> warning.expires <= safety.safetyTick);
    }

    static void reset() {
        var safety = components();
        safety.contacts.clear();
        safety.brakes.clear();
        safety.travelLimits.clear();
        safety.warnings.clear();
        safety.safetyTick = 0;
    }
}
