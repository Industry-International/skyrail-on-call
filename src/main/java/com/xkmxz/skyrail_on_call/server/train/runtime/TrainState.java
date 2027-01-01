package com.xkmxz.skyrail_on_call.server.train.runtime;

import com.simibubi.create.content.trains.entity.Train;
import com.xkmxz.skyrail_on_call.server.train.lifecycle.TemporaryTrains;
import java.util.UUID;
import net.minecraft.core.GlobalPos;

/** 只保留索引需要的属性，行程、认领及占用状态仍以列车上的数据为准。 */
record TrainState(UUID id, Train train, boolean temporary, GlobalPos station) {
    static TrainState capture(Train train, TrainState previous) {
        var data = TemporaryTrains.data(train);
        boolean temporary = TemporaryTrains.isTemporary(data);
        var station = data.skyrail$station();
        if (previous != null && previous.train == train && previous.temporary == temporary
            && previous.station == station) return previous;
        return new TrainState(train.id, train, temporary, station);
    }
}
