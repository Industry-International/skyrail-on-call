package com.xkmxz.skyrail_on_call.server.train.component;

import com.simibubi.create.content.trains.entity.Train;
import com.xkmxz.skyrail_on_call.server.train.navigation.CollectionRun;
import com.xkmxz.skyrail_on_call.server.train.navigation.Trip;
import com.xkmxz.skyrail_on_call.server.train.runtime.ComponentLifecycle;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.GlobalPos;

public final class NavigationComponents {
    public NavigationComponents(ComponentLifecycle events) {
        events.onDetach(this::detach);
    }

    private final Map<UUID, Trip> trips = new HashMap<>();
    private final Map<UUID, CollectionRun> collections = new HashMap<>();

    private final Map<UUID, Trip> activeByTrain = new HashMap<>();
    private final Map<GlobalPos, List<Trip>> activeBySign = new HashMap<>();
    private final Map<UUID, Trip> tripView = Collections.unmodifiableMap(trips);
    private final Map<UUID, CollectionRun> collectionView = Collections.unmodifiableMap(collections);
    private boolean indexDirty;
    private List<Map.Entry<UUID, Trip>> tripSnapshot;
    private List<CollectionRun> collectionSnapshot;

    public List<Map.Entry<UUID, Trip>> tripSnapshot() {
        if (tripSnapshot == null) tripSnapshot = trips.entrySet().stream().map(Map.Entry::copyOf).toList();
        return tripSnapshot;
    }

    public List<CollectionRun> collectionSnapshot() {
        if (collectionSnapshot == null) collectionSnapshot = List.copyOf(collections.values());
        return collectionSnapshot;
    }

    public Map<UUID, Trip> trips() {
        return tripView;
    }

    public Trip register(UUID player, Trip trip) {
        invalidate();
        tripSnapshot = null;
        return trips.put(player, trip);
    }

    public boolean remove(UUID player, Trip trip) {
        if (!trips.remove(player, trip)) return false;
        tripSnapshot = null;
        invalidate();
        return true;
    }

    public Map<UUID, CollectionRun> collections() {
        return collectionView;
    }

    public void collect(UUID id, CollectionRun run) {
        collectionSnapshot = null;
        collections.put(id, run);
    }

    public CollectionRun cancelCollection(UUID id) {
        collectionSnapshot = null;
        return collections.remove(id);
    }

    public void finishCollection(UUID id, CollectionRun run) {
        if (collections.remove(id, run)) collectionSnapshot = null;
    }

    public List<Trip> atSign(GlobalPos sign) {
        refreshIndexes();
        return Collections.unmodifiableList(activeBySign.getOrDefault(sign, List.of()));
    }

    public Trip activeByTrain(UUID id) {
        var run = collections().get(id);
        if (run != null && run.trip().currentTrain() != null) return run.trip();
        var trip = byTrain(id);
        return trip != null && trip.currentTrain() != null ? trip : null;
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
            if (trip.train() != null) activeByTrain.putIfAbsent(trip.train(), trip);
            indexSign(trip.origin, trip);
            indexSign(trip.destinationSign(), trip);
            if (trip.pickupStation() != null) indexSign(trip.pickupStation().sign(), trip);
        }
        indexDirty = false;
    }

    private void detach(Train train) {
        var run = collections.get(train.id);
        if (run != null && run.trip().boundTo(train)) finishCollection(train.id, run);
        invalidate();
    }
}
