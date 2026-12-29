package com.xkmxz.skyrail_on_call.server.train.journey;

import com.simibubi.create.content.trains.entity.Train;
import com.simibubi.create.content.trains.graph.DiscoveredPath;
import com.simibubi.create.content.trains.graph.EdgePointType;
import com.simibubi.create.content.trains.graph.TrackEdge;
import com.simibubi.create.content.trains.graph.TrackGraph;
import com.simibubi.create.content.trains.graph.TrackNode;
import com.simibubi.create.content.trains.station.GlobalStation;
import java.util.UUID;
import java.util.function.Supplier;
import net.createmod.catnip.data.Couple;
import net.minecraft.world.phys.Vec3;

public final class RemoteTrackDestination extends GlobalStation {
    private static final ThreadLocal<Train> STARTING_AUTOMATIC = new ThreadLocal<>();
    private boolean automatic;
    final TrackGraph graph;
    final TrackEdge edge;
    final TrackEdge reverse;
    final Vec3 location;

    RemoteTrackDestination(TrackGraph graph, TrackEdge edge, TrackEdge reverse, double fraction) {
        this.graph = graph;
        this.edge = edge;
        this.reverse = reverse;
        location = edge.getPosition(graph, fraction);
        setId(UUID.randomUUID());
        setType(EdgePointType.STATION);
        setLocation(Couple.create(edge.node1.getLocation(), edge.node2.getLocation()), edge.getLength() * fraction);
    }

    boolean isOn(TrackGraph currentGraph) {
        return currentGraph == graph
            && graph.getConnection(Couple.create(edge.node1, edge.node2)) == edge
            && graph.getConnection(Couple.create(edge.node2, edge.node1)) == reverse;
    }

    @Override
    public boolean canApproachFrom(TrackNode side) {
        return side == edge.node2;
    }

    public <T> T withEdgePoint(Supplier<T> action) {
        edge.getEdgeData().addPoint(graph, this);
        reverse.getEdgeData().addPoint(graph, this);
        try {
            return action.get();
        } finally {
            reverse.getEdgeData().removePoint(graph, this);
            edge.getEdgeData().removePoint(graph, this);
        }
    }

    double startAutomatic(Train train, DiscoveredPath path) {
        automatic = true;
        STARTING_AUTOMATIC.set(train);
        try {
            return withEdgePoint(() -> train.navigation.startNavigation(path));
        } finally {
            STARTING_AUTOMATIC.remove();
        }
    }

    public static boolean hasAutomaticConductor(Train train) {
        return STARTING_AUTOMATIC.get() == train
            || train.navigation.destination instanceof RemoteTrackDestination remote && remote.automatic;
    }

    public void finishArrival(Train train) {
        NavigationTrips.arrived(train, this);
        train.currentStation = null;
        train.reservedSignalBlocks.clear();
        cancelReservation(train);
    }

    public void tick(Train train, Runnable tick) {
        if (!isOn(train.graph) || train.derailed) {
            train.navigation.cancelNavigation();
            train.speedBeforeStall = null;
            CallJourney.drive(train, 0);
            tick.run();
            return;
        }
        withEdgePoint(() -> {
            tick.run();
            return null;
        });
    }
}
