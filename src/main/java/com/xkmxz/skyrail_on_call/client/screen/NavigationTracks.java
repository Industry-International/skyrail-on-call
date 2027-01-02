package com.xkmxz.skyrail_on_call.client.screen;

import com.simibubi.create.CreateClient;
import com.simibubi.create.content.trains.graph.TrackGraph;
import com.xkmxz.skyrail_on_call.server.train.signal.SignalControl.TrackRevision;
import com.xkmxz.skyrail_on_call.train.TrackGeometry;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

public final class NavigationTracks {
    private record Version(long revision, int checksum) {}
    private ResourceKey<Level> dimension;
    private Map<TrackGraph, Version> versions = Map.of();
    private List<TrackGeometry> tracks = List.of();
    List<List<Vec3>> paths = List.of();
    private double tolerance;

    private WeakReference<ClientLevel> owner = new WeakReference<>(null);

    public void unload(ClientLevel level) {
        if (owner.refersTo(level)) clear();
    }

    public void clear() {
        owner.clear();
        dimension = null;
        versions = Map.of();
        tracks = List.of();
        paths = List.of();
        tolerance = 0;
    }

    boolean update(ClientLevel level) {
        if (!owner.refersTo(level)) {
            clear();
            owner = new WeakReference<>(level);
        }
        var current = new HashMap<TrackGraph, Version>();
        for (var graph : CreateClient.RAILWAYS.trackNetworks.values()) {
            current.put(graph, new Version(((TrackRevision) graph).skyrail$revision(), graph.getChecksum()));
        }
        if (level.dimension().equals(dimension) && current.equals(versions)) return false;
        var curves = new ArrayList<TrackGeometry>();
        for (var graph : CreateClient.RAILWAYS.trackNetworks.values()) {
            for (var location : graph.getNodes()) {
                if (!level.dimension().equals(location.getDimension())) continue;
                for (var edge : graph.getConnectionsFrom(graph.locateNode(location)).values()) {
                    if (edge.isInterDimensional() || edge.node1.getNetId() >= edge.node2.getNetId()) continue;
                    curves.add(TrackGeometry.of(graph, edge, 0, 1));
                }
            }
        }
        dimension = level.dimension();
        versions = current;
        tracks = curves;
        tolerance = 0;
        return true;
    }

    boolean resample(double requested) {
        if (tolerance == requested) return false;
        paths = NavigationScreen.sample(tracks, requested);
        tolerance = requested;
        return true;
    }
}
