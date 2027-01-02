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
        preparation = new TrainPreparation(budget, caches);
        calls = new CallDispatch(preparation, budget, caches);
        events.onDetach(this::detach);
        events.onUnload(level -> {
            activeEditors.remove(level);
            // 世界由服务端管理，这里只比较实例身份。
            //noinspection resource
            trackChecks.removeIf(check -> check.level() == level);
        });
        events.onUnload(calls::unload);
        events.onUnload(preparation::unload);
        events.onShutdown(this::close);
    }

    final Map<ServerLevel, Set<BlockPos>> activeEditors = new WeakHashMap<>();
    final ArrayDeque<TrackConnections.Check> trackChecks = new ArrayDeque<>();
    private final DispatchBudget budget = new DispatchBudget();
    final TrainPreparation preparation;
    final CallDispatch calls;

    public void metrics(Map<String, Long> values) {
        calls.metrics(values);
        preparation.metrics(values);
    }

    public void describeDispatch(java.util.function.Consumer<String> output) {
        output.accept("轨道检查队列=" + trackChecks.size() + " 编辑维度=" + activeEditors.size());
        calls.describe(output);
    }

    public void dispatch(long now) {
        TrainRuntime.expect(TrainPhase.LIFECYCLE);
        calls.releaseCompleted();
        budget.beginTick();
        calls.tick(now);
        preparation.tick();
        budget.finishDispatch();
    }

    public void warmup(MinecraftServer server) {
        budget.beginWarmup();
        calls.warmup(server);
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
