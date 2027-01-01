package com.xkmxz.skyrail_on_call.server.train.journey;

import com.simibubi.create.content.trains.entity.Train;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

/** 每个服务端一组稀疏组件。按实际列车实例存取，避免同 UUID 的替换车继承旧组件。 */
public final class JourneyComponents {
    final Map<Train, StationStops> stops = new HashMap<>();
    final Map<Train, DriverCruise.Session> sessions = new HashMap<>();
    final Map<Train, DriverCruise.Cruise> cruises = new HashMap<>();

    final Map<Train, TrainSafety.Contact> contacts = new HashMap<>();
    final Set<Train> brakes = new HashSet<>();
    final Map<Train, TrainSafety.Warning> warnings = new HashMap<>();
    long safetyTick;

    // 会车规划依赖登记顺序。
    final Map<Train, RailTraffic.Route> routes = new LinkedHashMap<>();
    final Set<Train> cruising = new HashSet<>();
    final Map<Train, RailTraffic.Dispatch> dispatches = new HashMap<>();
    long trafficTick;
    long sequence;

    // 巡航预留只参与 Create 每刻重建的占用表。
    final Map<Train, SignalControl.Scan> scans = new HashMap<>();

    final Map<ResourceKey<Level>, RailTraffic.BodyGrid> bodies = new HashMap<>();
    final Map<ResourceKey<Level>, RailTraffic.BodyGrid> protectedBodies = new HashMap<>();
    long bodyQueries;
    long bodyBuilds;
    long bodyUpdates;

    public record BodyStatistics(long queries, long builds, long updates) {}

    public BodyStatistics bodyStatistics() {
        return new BodyStatistics(bodyQueries, bodyBuilds, bodyUpdates);
    }

    public void clearBodies() {
        bodies.clear();
        protectedBodies.clear();
    }

    public void moved(Train train) {
        if (!bodies.isEmpty()) for (var grid : bodies.values()) grid.moved(train);
        if (!protectedBodies.isEmpty()) for (var grid : protectedBodies.values()) grid.moved(train);
    }

    public void registryChanged(Train train) {
        for (var grid : bodies.values()) grid.moved(train);
        protectionChanged(train);
    }

    public void protectionChanged(Train train) {
        for (var grid : protectedBodies.values()) grid.protectionChanged(train);
    }

    public void detach(Train train) {
        sessions.remove(train);
        if (cruises.containsKey(train)) DriverCruise.end(train);
        else SignalControl.release(train);
        stops.remove(train);
        contacts.remove(train);
        brakes.remove(train);
        warnings.remove(train);
        cruising.remove(train);
        routes.remove(train);
        if (dispatches.containsKey(train)) RailTraffic.forget(train);
    }
}
