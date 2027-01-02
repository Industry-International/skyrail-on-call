package com.xkmxz.skyrail_on_call.server.train.component;

import com.simibubi.create.content.trains.entity.Train;
import com.xkmxz.skyrail_on_call.server.train.driving.DriverSession;
import com.xkmxz.skyrail_on_call.server.train.journey.StationStops;
import com.xkmxz.skyrail_on_call.server.train.motion.MotionResolver;
import com.xkmxz.skyrail_on_call.server.train.runtime.ComponentLifecycle;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.BiPredicate;
import java.util.function.Consumer;

public final class DrivingComponents {
    public DrivingComponents(ComponentLifecycle events) {
        events.onDetach(this::detach);
        events.onLogout(player -> sessions.values().removeIf(session -> session.belongsTo(player)));
    }

    private final Map<Train, StationStops> stops = new HashMap<>();
    private final Map<Train, DriverSession> sessions = new HashMap<>();
    private final Map<Train, Cruise> cruises = new HashMap<>();

    public record Cruise(int cabForward, int gear, UUID claimant) {}

    public DriverSession session(Train train) {
        return sessions.get(train);
    }

    public void startSession(Train train, DriverSession session) {
        sessions.put(train, session);
    }

    public void forEachSession(BiConsumer<Train, DriverSession> action) {
        sessions.forEach(action);
    }

    public void removeSessions(BiPredicate<Train, DriverSession> expired) {
        sessions.entrySet().removeIf(entry -> expired.test(entry.getKey(), entry.getValue()));
    }

    public Cruise cruise(Train train) {
        return cruises.get(train);
    }

    public void setCruise(Train train, Cruise cruise) {
        cruises.put(train, cruise);
    }

    public void endCruise(Train train) {
        cruises.remove(train);
    }

    public void removeCruises(BiPredicate<Train, Cruise> expired, Consumer<Train> release) {
        var iterator = cruises.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            var train = entry.getKey();
            if (!expired.test(train, entry.getValue())) continue;
            iterator.remove();
            release.accept(train);
        }
    }

    public StationStops stops(Train train) {
        return stops.get(train);
    }

    public StationStops updateStops(Train train, BiFunction<Train, StationStops, StationStops> update) {
        return stops.compute(train, update);
    }

    public void removeStops(BiPredicate<Train, StationStops> expired) {
        stops.entrySet().removeIf(entry -> expired.test(entry.getKey(), entry.getValue()));
    }

    private void detach(Train train) {
        if (cruises.containsKey(train)) MotionResolver.release(train);
        sessions.remove(train);
        stops.remove(train);
        cruises.remove(train);
    }
}
