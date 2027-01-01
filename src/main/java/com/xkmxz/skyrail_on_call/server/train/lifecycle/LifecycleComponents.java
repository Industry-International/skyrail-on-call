package com.xkmxz.skyrail_on_call.server.train.lifecycle;

import com.simibubi.create.content.trains.entity.Train;
import java.util.ArrayDeque;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

/** 随服务端创建。区块票据和预加载线程需要在世界关闭前释放。 */
public final class LifecycleComponents {
    final Map<ServerLevel, Set<BlockPos>> activeEditors = new WeakHashMap<>();
    final ArrayDeque<TrackConnections.Check> trackChecks = new ArrayDeque<>();
    final TrainPreparation preparation = new TrainPreparation();
    final CallDispatch calls = new CallDispatch(preparation);

    public void dispatch(long now) {
        calls.releaseCompleted();
        calls.tick(now);
        preparation.tick();
    }

    public void detach(Train train) {
        calls.release(train);
    }

    public void close() {
        trackChecks.clear();
        activeEditors.clear();
        preparation.close();
        calls.close();
    }
}
