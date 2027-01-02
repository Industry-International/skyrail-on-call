package com.xkmxz.skyrail_on_call.server.train.lifecycle;

import com.xkmxz.skyrail_on_call.server.train.cache.CacheManager;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainPhase;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainRuntime;
import com.simibubi.create.content.trains.entity.Train;
import com.xkmxz.skyrail_on_call.server.train.runtime.ComponentLifecycle;
import java.util.ArrayDeque;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

/** 随服务端创建。区块票据和预加载线程需要在世界关闭前释放。 */
public final class LifecycleComponents {
    public LifecycleComponents(ComponentLifecycle events, CacheManager caches) {
        calls = new CallDispatch(preparation, budget, caches);
        events.onDetach(this::detach);
        events.onShutdown(this::close);
    }

    final Map<ServerLevel, Set<BlockPos>> activeEditors = new WeakHashMap<>();
    final ArrayDeque<TrackConnections.Check> trackChecks = new ArrayDeque<>();
    private final DispatchBudget budget = new DispatchBudget();
    final TrainPreparation preparation = new TrainPreparation(budget);
    final CallDispatch calls;

    public void describeDispatch(java.util.function.Consumer<String> output) {
        output.accept("轨道检查队列=" + trackChecks.size() + " 编辑维度=" + activeEditors.size());
        calls.describe(output);
    }

    public void dispatch(MinecraftServer server, long now) {
        TrainRuntime.expect(TrainPhase.LIFECYCLE);
        calls.releaseCompleted();
        budget.beginTick();
        calls.tick(now);
        preparation.tick();
        calls.warmup(server);
        if (budget.timeLeft() && TrainRuntime.warmupAllowed(server)) TrainRuntime.geometry().preload(server);
    }

    private void detach(Train train) {
        calls.release(train);
    }

    private void close() {
        trackChecks.clear();
        activeEditors.clear();
        try {
            preparation.close();
        } finally {
            calls.close();
        }
    }
}
