package com.xkmxz.skyrail_on_call.server.train.runtime;

import com.simibubi.create.Create;
import com.simibubi.create.content.trains.entity.Train;
import com.xkmxz.skyrail_on_call.server.train.component.JourneyComponents;
import com.xkmxz.skyrail_on_call.server.train.network.TrainSyncQueue;
import java.util.UUID;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

/** 索引与防撞资格同步更新，只有客户端可见的变化交给同步队列。 */
final class TrainChanges {
    private final TrainIndex index;
    private final JourneyComponents components;
    private final TrainSyncQueue sync;

    TrainChanges(TrainIndex index, JourneyComponents components, TrainSyncQueue sync) {
        this.index = index;
        this.components = components;
        this.sync = sync;
    }

    void registryChanged(UUID id) {
        var previous = index.indexed(id);
        index.changed(id);
        var registered = Create.RAILWAYS.trains.get(id);
        if (previous != registered) {
            components.navigation.invalidate();
            if (previous != null) {
                components.registryChanged(previous);
                sync.changed(previous, TrainChange.REMOVED, null);
            }
        }
        if (registered == null) return;
        index.signalChanged(registered);
        index.moved(registered);
        components.registryChanged(registered);
        if (previous != registered)
            sync.changed(registered, previous == null ? TrainChange.REGISTERED : TrainChange.REPLACED, null);
    }

    void moved(Train train, ResourceKey<Level> dimension) {
        if (dimension == null) {
            index.moved(train);
            components.moved(train);
        } else {
            components.moved(train, dimension);
        }
    }

    void changed(Train train, TrainChange change, UUID previousOwner) {
        if (change == TrainChange.POSITION) {
            moved(train, null);
            return;
        }
        var registry = Create.RAILWAYS.trains;
        if (registry == null || change != TrainChange.REMOVE && registry.get(train.id) != train) return;
        switch (change) {
            case OWNER, IDENTITY, STATION, FORMATION -> {
                index.changed(train.id);
                components.protectionChanged(train);
            }
            case SIGNAL -> index.signalChanged(train);
            case PROTECTION, NAVIGATION, ROUTE -> components.protectionChanged(train);
            case SPAWN, REMOVE -> { /* 注册表钩子已同步索引。 */ }
            default -> throw new IllegalArgumentException("Registry event requires registryChanged: " + change);
        }
        sync.changed(train, change, previousOwner);
    }
}
