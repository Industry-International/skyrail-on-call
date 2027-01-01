package com.xkmxz.skyrail_on_call.server.train.runtime;

import com.simibubi.create.content.trains.entity.Train;
import com.xkmxz.skyrail_on_call.server.train.lifecycle.TemporaryTrains;
import java.util.UUID;
import net.minecraft.core.GlobalPos;

/** 只保留索引需要的属性，行程、认领及占用状态仍以列车上的数据为准。 */
record TrainState(UUID id, Train train, boolean temporary, UUID claimant, GlobalPos station) {
    static TrainState capture(Train train, TrainState previous) {
        var data = TemporaryTrains.data(train);
        boolean temporary = TrainIdentity.from(data) == TrainIdentity.TEMPORARY;
        var claimant = data.skyrail$claimant();
        var station = data.skyrail$station();
        if (previous != null && previous.train == train && previous.temporary == temporary
            && java.util.Objects.equals(previous.claimant, claimant) && previous.station == station) return previous;
        return new TrainState(train.id, train, temporary, claimant, station);
    }
}
