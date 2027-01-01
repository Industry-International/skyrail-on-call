package com.xkmxz.skyrail_on_call.server.train.runtime;

import com.simibubi.create.Create;
import com.simibubi.create.content.trains.entity.Train;
import com.xkmxz.skyrail_on_call.server.train.lifecycle.TemporaryTrains;
import com.xkmxz.skyrail_on_call.train.state.TemporaryTrain;

/** 从列车上的归属字段实时判断身份。认领过程中，旧的生成标记可能仍然存在。 */
public enum TrainIdentity {
    ORDINARY, TEMPORARY, CLAIMED;

    public static TrainIdentity of(Train train) {
        return from(TemporaryTrains.data(train));
    }

    public static TrainIdentity from(TemporaryTrain data) {
        if (data.skyrail$claimant() != null) return CLAIMED;
        return hasSpawnMarker(data) ? TEMPORARY : ORDINARY;
    }

    private static boolean hasSpawnMarker(TemporaryTrain data) {
        return data.skyrail$station() != null || data.skyrail$commandSpawned();
    }

    /** 编辑和拆解检查还需识别只保留模板记录的列车。 */
    public static boolean isSummoned(Train train) {
        var data = TemporaryTrains.data(train);
        return !data.skyrail$templateId().isEmpty() || hasSpawnMarker(data);
    }

    public boolean isManaged() {
        return this != ORDINARY;
    }

    public static boolean isCurrent(Train train) {
        return !train.invalid && Create.RAILWAYS.trains.get(train.id) == train;
    }

    public static boolean isCurrentManaged(Train train) {
        return isCurrent(train) && of(train).isManaged();
    }
}
