package com.xkmxz.skyrail_on_call.server.train.traffic;

import com.simibubi.create.content.trains.entity.Train;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongSupplier;
import net.minecraft.world.phys.Vec3;

public final class Dispatch {
    private final LongSupplier clock;
    final long order;

    public Dispatch(LongSupplier clock, long order) {
        this.clock = clock;
        this.order = order;
    }

    final Set<Train> yieldsTo = new HashSet<>();
    final Set<Train> checkedDetours = new HashSet<>();
    final Set<Train> singleTrack = new HashSet<>();
    Train candidate;
    Train oncoming;
    Train deferredPeer;
    long nextDetour;
    Train blocker;
    Map<Train, Set<UUID>> signalBlocks = Map.of();
    Train physicalBlocker;
    long blockedSince;
    Vec3 obstruction;
    long since;
    long lastCheck;
    long retryAt;
    int attempts;
    boolean loaded;

    public void forget(Train train) {
        yieldsTo.remove(train);
        checkedDetours.remove(train);
        singleTrack.remove(train);
        if (oncoming == train) oncoming = null;
        if (deferredPeer == train) deferredPeer = null;
    }

    int priority() {
        long age = blocker == null ? 0 : clock.getAsLong() - since;
        return (loaded ? 1 : 0) + (int) Math.min(2, age / 600);
    }

    void update(Train other, Vec3 point) {
        lastCheck = clock.getAsLong();
        if (blocker != other) {
            since = clock.getAsLong();
        }
        blocker = other;
        obstruction = point;
    }

    void updateDependency(Map<Train, Set<UUID>> signals) {
        if (physicalBlocker != blocker || !signals.equals(signalBlocks)) {
            blockedSince = clock.getAsLong();
            retryAt = 0;
            attempts = 0;
            physicalBlocker = blocker;
            signalBlocks = signals;
        }
    }

    @SuppressWarnings("BooleanMethodIsAlwaysInverted")
    boolean ready(Train train) {
        return (physicalBlocker != null || !signalBlocks.isEmpty()) && clock.getAsLong() - blockedSince >= 100
            && clock.getAsLong() >= retryAt && Math.abs(train.speed) <= 0.01;
    }

    List<Train> dependencies() {
        var peers = new ArrayList<>(signalBlocks.keySet());
        peers.sort(Comparator.comparing(train -> train.id));
        if (physicalBlocker != null && !signalBlocks.containsKey(physicalBlocker)) peers.add(physicalBlocker);
        return peers;
    }
}
