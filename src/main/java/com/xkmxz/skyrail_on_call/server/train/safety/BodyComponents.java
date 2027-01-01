package com.xkmxz.skyrail_on_call.server.train.safety;

import com.simibubi.create.content.trains.entity.Train;
import com.xkmxz.skyrail_on_call.server.train.component.JourneyComponents;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

public final class BodyComponents {
    final Map<ResourceKey<Level>, TrainBodyGrid> bodies = new HashMap<>();
    long bodyQueries;
    long bodyBuilds;
    long bodyUpdates;

    public JourneyComponents.BodyStatistics statistics() {
        return new JourneyComponents.BodyStatistics(bodyQueries, bodyBuilds, bodyUpdates);
    }

    public void beginTick() {
        for (var grid : bodies.values()) grid.beginTick();
    }

    public void clearBodies() {
        bodies.clear();
    }

    public void moved(Train train) {
        if (bodies.isEmpty()) return;
        // 旧维度需要删除离开的线段，新维度需要捕获刚进入的车体。
        for (var grid : bodies.values()) grid.invalidateExisting(train);
        if (train.graph == null || train.invalid) return;
        ResourceKey<Level> previous = null;
        for (var car : train.carriages) {
            var node = car.getLeadingPoint().node1;
            if (node == null) continue;
            var dimension = node.getLocation().getDimension();
            if (dimension == previous) continue;
            previous = dimension;
            moved(train, dimension);
        }
    }

    public void moved(Train train, ResourceKey<Level> dimension) {
        var grid = bodies.get(dimension);
        if (grid != null) grid.moved(train);
    }

    public void registryChanged(Train train) {
        for (var grid : bodies.values()) grid.moved(train);
    }

    public void protectionChanged(Train train) {
        for (var grid : bodies.values()) grid.invalidateExisting(train);
    }
}
