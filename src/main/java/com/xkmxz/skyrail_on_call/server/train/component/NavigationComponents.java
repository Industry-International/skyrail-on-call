package com.xkmxz.skyrail_on_call.server.train.component;

import com.simibubi.create.content.trains.entity.Train;
import com.xkmxz.skyrail_on_call.server.train.navigation.NavigationTrips.Trip;
import com.xkmxz.skyrail_on_call.server.train.navigation.NavigationTrips;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.GlobalPos;

public final class NavigationComponents {
    public final Map<UUID, Trip> trips = new HashMap<>();
    public final Map<UUID, NavigationTrips.CollectionRun> collections = new HashMap<>();

    private final Map<UUID, Trip> activeByTrain = new HashMap<>();
    private final Map<GlobalPos, List<Trip>> activeBySign = new HashMap<>();
    private boolean indexDirty;

    public List<Trip> atSign(GlobalPos sign) {
        refreshIndexes();
        return activeBySign.getOrDefault(sign, List.of());
    }

    public Trip byTrain(UUID id) {
        refreshIndexes();
        return activeByTrain.get(id);
    }

    public void invalidate() {
        if (indexDirty) return;
        activeByTrain.clear();
        activeBySign.clear();
        indexDirty = true;
    }

    private void indexSign(GlobalPos sign, Trip trip) {
        if (sign == null) return;
        var matches = activeBySign.computeIfAbsent(sign, key -> new ArrayList<>());
        if (matches.isEmpty() || matches.getLast() != trip) matches.add(trip);
    }

    private void refreshIndexes() {
        if (!indexDirty) return;
        for (var trip : trips.values()) {
            if (!trip.active() || !trip.available()) continue;
            if (trip.train != null) activeByTrain.putIfAbsent(trip.train, trip);
            indexSign(trip.origin, trip);
            indexSign(trip.destinationSign, trip);
            if (trip.pickupStation() != null) indexSign(trip.pickupStation().sign(), trip);
        }
        indexDirty = false;
    }

    void detach(Train train) {
        var run = collections.get(train.id);
        if (run != null && run.trip().boundTo(train)) collections.remove(train.id);
        invalidate();
    }
}
