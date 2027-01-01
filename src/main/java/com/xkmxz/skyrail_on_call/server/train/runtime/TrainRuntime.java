package com.xkmxz.skyrail_on_call.server.train.runtime;

import com.simibubi.create.content.trains.entity.Train;
import com.xkmxz.skyrail_on_call.server.train.component.JourneyComponents;
import com.xkmxz.skyrail_on_call.server.train.driving.DriverCruise;
import com.xkmxz.skyrail_on_call.server.train.journey.StationStops;
import com.xkmxz.skyrail_on_call.server.train.lifecycle.LifecycleComponents;
import com.xkmxz.skyrail_on_call.server.train.lifecycle.TemporaryTrains;
import com.xkmxz.skyrail_on_call.server.train.lifecycle.TrackConnections;
import com.xkmxz.skyrail_on_call.server.train.navigation.NavigationTrips;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainTimings.Stage;
import com.xkmxz.skyrail_on_call.server.train.safety.TrainSafety;
import com.xkmxz.skyrail_on_call.server.train.signal.SignalControl;
import com.xkmxz.skyrail_on_call.server.train.traffic.RailTraffic;
import java.util.UUID;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.event.entity.EntityMountEvent;
import net.neoforged.neoforge.event.server.ServerAboutToStartEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** 与 Create 的服务端铁路管理器同生命周期。组件按实例稀疏存储，私有类型由各系统定义。 */
public final class TrainRuntime {
    public interface Motion {
        void skyrail$wheelMoved(ResourceKey<Level> dimension);
    }

    private static volatile TrainRuntime current = new TrainRuntime(null);

    private final MinecraftServer server;
    private final JourneyComponents components = new JourneyComponents();
    private final LifecycleComponents lifecycle = new LifecycleComponents();
    private final TrainTimings timings = new TrainTimings();
    private final TrainIndex index = new TrainIndex();
    private final TrainTickContext context = new TrainTickContext();

    private TrainRuntime(MinecraftServer server) {
        this.server = server;
    }

    public static TrainTimings timings() {
        return current.timings;
    }

    public static JourneyComponents components() {
        return current.components;
    }

    public static LifecycleComponents lifecycle() {
        return current.lifecycle;
    }

    public static void start(ServerAboutToStartEvent event) {
        current = new TrainRuntime(event.getServer());
    }

    public static void stopping(ServerStoppingEvent event) {
        var runtime = current;
        if (runtime.server != event.getServer()) return;
        try {
            runtime.lifecycle.close();
        } finally {
            runtime.components.close();
        }
    }

    public static void stop(ServerStoppedEvent event) {
        if (current.server != event.getServer()) return;
        current = new TrainRuntime(null);
    }

    private void detach(Train train) {
        lifecycle.detach(train);
        components.detach(train);
    }

    public static void ridersChanged(EntityMountEvent event) {
        var runtime = current;
        if (event.getEntityMounting() instanceof ServerPlayer player && player.server == runtime.server
            && runtime.onServer()) runtime.context.invalidateRiders();
    }

    public static void beforeTick(ServerTickEvent.Pre event) {
        var runtime = current;
        if (event.getServer() != runtime.server) return;
        runtime.components.spatial.beginTick();
        runtime.index.beginTick(event.getServer().getTickCount());
    }

    // 移动前的制动和碰撞拦截留在 Create 的列车钩子中。这里按原顺序推进移动后的系统。
    public static void afterTick(ServerTickEvent.Post event) {
        var runtime = current;
        var server = event.getServer();
        if (runtime.server != server) return;
        var context = runtime.context;
        var timings = runtime.timings;
        long start = System.nanoTime();
        context.update(server);
        try {
            TrackConnections.tick(server.getTickCount());
            if (runtime.index.refresh()) runtime.components.clearBodies();
            runtime.index.releaseRetired(runtime::detach);
            start = timings.record(Stage.INDEX, start);
            TrainSafety.finishTick();
            start = timings.record(Stage.SAFETY, start);
            RailTraffic.cleanup();
            start = timings.record(Stage.TRAFFIC, start);
            TemporaryTrains.tick(context);
            start = timings.record(Stage.LIFECYCLE, start);
            runtime.lifecycle.dispatch(context.gameTime());
            start = timings.record(Stage.DISPATCH, start);
            NavigationTrips.tick(server, context.gameTime());
            start = timings.record(Stage.NAVIGATION, start);
            DriverCruise.tick(server);
            start = timings.record(Stage.DRIVING, start);
            SignalControl.finishTick();
            start = timings.record(Stage.SIGNAL, start);
            StationStops.tick();
            start = timings.record(Stage.STATION, start);
            DriverCruise.finishTick(context);
            timings.record(Stage.DRIVING, start);
        } finally {
            // 移动后的巡航和行程仍要遵守本刻制动，下一刻重新探测。
            runtime.components.finishMotion();
            context.clear();
            timings.finishTick();
        }
    }

    public static TrainIndex index() {
        var runtime = current;
        if (runtime.server != null && runtime.index.refresh()) runtime.components.clearBodies();
        return runtime.index;
    }

    private boolean onServer() {
        return server != null && server.isSameThread();
    }

    public static void registryChanged(UUID id) {
        var runtime = current;
        if (!runtime.onServer()) return;
        var previous = runtime.index.indexed(id);
        runtime.index.changed(id);
        var registered = runtime.index.indexed(id);
        if (previous != null && previous != registered) runtime.components.registryChanged(previous);
        if (registered != null) {
            runtime.index.signalChanged(registered);
            runtime.index.moved(registered);
            runtime.components.registryChanged(registered);
        }
    }

    public static void changed(Train train) {
        var runtime = current;
        if (!runtime.onServer()) return;
        runtime.index.changed(train.id);
        runtime.components.protectionChanged(train);
    }

    public static void moved(Train train) {
        var runtime = current;
        if (!runtime.onServer()) return;
        runtime.index.moved(train);
        runtime.components.moved(train);
    }

    public static void signalChanged(Train train) {
        var runtime = current;
        if (runtime.onServer()) runtime.index.signalChanged(train);
    }

    public static void protectionChanged(Train train) {
        var runtime = current;
        if (train == null || !runtime.onServer()) return;
        runtime.components.protectionChanged(train);
    }
}
