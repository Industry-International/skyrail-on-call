package com.xkmxz.skyrail_on_call.server.train.runtime;

import com.simibubi.create.content.trains.entity.Train;
import com.xkmxz.skyrail_on_call.server.train.journey.DriverCruise;
import com.xkmxz.skyrail_on_call.server.train.journey.JourneyComponents;
import com.xkmxz.skyrail_on_call.server.train.journey.NavigationTrips;
import com.xkmxz.skyrail_on_call.server.train.journey.RailTraffic;
import com.xkmxz.skyrail_on_call.server.train.lifecycle.TemporaryTrains;
import java.util.UUID;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.Level;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.event.entity.EntityMountEvent;
import net.neoforged.neoforge.event.server.ServerAboutToStartEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** 与 Create 的服务端铁路管理器同生命周期。组件按实例稀疏存储，私有类型由各系统定义。 */
public final class TrainRuntime {
    public interface Motion {
        void skyrail$wheelMoved(ResourceKey<Level> dimension);
    }

    private static volatile TrainRuntime current = new TrainRuntime(null);

    private final MinecraftServer server;
    private final JourneyComponents components = new JourneyComponents();
    private final TrainIndex index = new TrainIndex();
    private final TrainTickContext context = new TrainTickContext();

    private TrainRuntime(MinecraftServer server) {
        this.server = server;
    }

    public static JourneyComponents components() {
        return current.components;
    }

    public static void start(ServerAboutToStartEvent event) {
        current = new TrainRuntime(event.getServer());
    }

    public static void stop(ServerStoppedEvent event) {
        if (current.server != event.getServer()) return;
        current = new TrainRuntime(null);
    }

    public static void ridersChanged(EntityMountEvent event) {
        var runtime = current;
        if (event.getEntityMounting() instanceof ServerPlayer player && player.server == runtime.server
            && runtime.onServer()) runtime.context.invalidateRiders();
    }

    public static void beforeTick(ServerTickEvent.Pre event) {
        var runtime = current;
        if (event.getServer() != runtime.server) return;
        runtime.components.clearBodies();
        runtime.index.beginTick(event.getServer().getTickCount());
    }

    // 移动前的制动和碰撞拦截留在 Create 的列车钩子中。这里按原顺序推进移动后的系统。
    public static void afterTick(ServerTickEvent.Post event) {
        var runtime = current;
        var server = event.getServer();
        if (runtime.server != server) return;
        var context = runtime.context;
        context.update(server);
        try {
            if (runtime.index.refresh()) runtime.components.clearBodies();
            runtime.index.releaseRetired(runtime.components);
            RailTraffic.cleanup();
            TemporaryTrains.tick(context);
            TemporaryTrains.dispatch(context.gameTime());
            NavigationTrips.tick(server, context.gameTime());
            DriverCruise.tick(server);
            DriverCruise.finishTick(context);
        } finally {
            // 移动后的巡航和行程仍要遵守本刻制动，下一刻重新探测。
            runtime.components.finishMotion();
            context.clear();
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
