package com.xkmxz.skyrail_on_call.server.train.safety;

import com.simibubi.create.Create;
import com.simibubi.create.content.trains.entity.Train;
import com.xkmxz.skyrail_on_call.server.train.component.JourneyComponents;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainIndex;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainRuntime;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainTimings.Stage;
import com.xkmxz.skyrail_on_call.server.train.runtime.ComponentLifecycle;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

public final class BodyComponents {
    public BodyComponents(ComponentLifecycle events) {
        events.onDetach(this::registryChanged);
        events.onBeginTick(this::beginTick);
        events.onShutdown(this::clearBodies);
    }

    final Map<ResourceKey<Level>, TrainBodyGrid> bodies = new HashMap<>();
    private final Map<Train, ResourceKey<Level>> dimensions = new HashMap<>();
    private boolean verify;
    long bodyQueries;
    long bodyBuilds;
    long bodyUpdates;

    public JourneyComponents.BodyStatistics statistics() {
        return new JourneyComponents.BodyStatistics(bodyQueries, bodyBuilds, bodyUpdates);
    }

    private void beginTick() {
        verify = !bodies.isEmpty();
    }

    // 只遍历一次注册表。普通列车只复核所在维度，跨维度和轮点不完整的列车逐网格复核。
    void verifyPositions(TrainIndex index) {
        if (!verify) return;
        long start = System.nanoTime();
        var only = bodies.size() == 1 ? bodies.values().iterator().next() : null;
        for (var train : index.bodyCandidates()) {
            if (only != null) {
                track(train);
                only.verify(train);
                continue;
            }
            var dimension = singleDimension(train);
            var previous = dimensions.put(train, dimension);
            if (dimension == null || previous != dimension) {
                for (var grid : bodies.values()) grid.verify(train);
            } else {
                var grid = bodies.get(dimension);
                if (grid != null) grid.verify(train);
            }
        }
        dimensions.keySet().removeIf(train -> {
            if (Create.RAILWAYS.trains.get(train.id) == train) return false;
            for (var grid : bodies.values()) grid.moved(train);
            return true;
        });
        verify = false;
        TrainRuntime.timings().record(Stage.BODY_VERIFY, start);
    }

    private static ResourceKey<Level> singleDimension(Train train) {
        if (train.invalid || train.graph == null) return null;
        ResourceKey<Level> dimension = null;
        for (var car : train.carriages) {
            var first = car.getLeadingPoint();
            var last = car.getTrailingPoint();
            if (first.edge == null || last.edge == null || first.node1 == null || last.node1 == null
                || first.edge.isInterDimensional() || last.edge.isInterDimensional()) return null;
            var current = first.node1.getLocation().getDimension();
            if (last.node1.getLocation().getDimension() != current
                || dimension != null && current != dimension) return null;
            dimension = current;
        }
        return dimension;
    }

    void track(Train train) {
        // 缓存初次建表时已有的实例，兜底处理绕过注册事件的替换。
        dimensions.putIfAbsent(train, null);
    }

    public void clearBodies() {
        bodies.clear();
        dimensions.clear();
        verify = false;
    }

    public void moved(Train train) {
        if (bodies.isEmpty()) return;
        dimensions.put(train, null);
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
        if (bodies.isEmpty()) return;
        if (Create.RAILWAYS.trains.get(train.id) == train) dimensions.put(train, null);
        else dimensions.remove(train);
        for (var grid : bodies.values()) grid.moved(train);
    }

    public void protectionChanged(Train train) {
        for (var grid : bodies.values()) grid.invalidateExisting(train);
    }
}
