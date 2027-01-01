package com.xkmxz.skyrail_on_call.server.train.physics;

import com.crystaelix.simurail.content.bogey.PhysicsBogeyBlockEntity;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

public final class PhysicsDrivingComponents {
    private int sequence;

    int nextSession() {
        return ++sequence;
    }

    final Map<UUID, PhysicsSession> drivers = new HashMap<>();
    final Map<ServerSubLevel, PhysicsStationCruise> preferences = new WeakHashMap<>();
    final Map<PhysicsBogeyBlockEntity, Float> virtualRpm = new ConcurrentHashMap<>();
    final Map<ServerSubLevel, PhysicsSession> stopping = new HashMap<>();
}
