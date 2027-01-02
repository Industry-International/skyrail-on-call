package com.xkmxz.skyrail_on_call.server.train.runtime;

import com.mojang.logging.LogUtils;
import com.simibubi.create.content.trains.entity.Train;
import com.xkmxz.skyrail_on_call.server.train.component.JourneyComponents;
import com.xkmxz.skyrail_on_call.server.train.driving.DriverCruise;
import com.xkmxz.skyrail_on_call.server.train.journey.StationStops;
import com.xkmxz.skyrail_on_call.server.train.lifecycle.LifecycleComponents;
import com.xkmxz.skyrail_on_call.server.train.lifecycle.TemporaryTrains;
import com.xkmxz.skyrail_on_call.server.train.lifecycle.TrackConnections;
import com.xkmxz.skyrail_on_call.server.train.navigation.NavigationTrips;
import com.xkmxz.skyrail_on_call.server.train.physics.PhysicsDrivingComponents;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainTimings.Stage;
import com.xkmxz.skyrail_on_call.server.train.traffic.RailTraffic;
import java.util.EnumSet;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import net.createmod.catnip.platform.CatnipServices;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.event.entity.EntityMountEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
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

    private static BiConsumer<MinecraftServer, PhysicsDrivingComponents> physicsTick;
    private static BiConsumer<ServerPlayer, PhysicsDrivingComponents> physicsLogout;
    private static Consumer<PhysicsDrivingComponents> physicsShutdown;
    private final MinecraftServer server;
    private final ComponentLifecycle events = new ComponentLifecycle();
    private TrainPhase phase = TrainPhase.IDLE;
    private final EnumSet<TrainPhase> reported = EnumSet.noneOf(TrainPhase.class);
    private final LifecycleComponents lifecycle = new LifecycleComponents(events);
    private final JourneyComponents components = new JourneyComponents(events);
    private final NetworkTraffic traffic = new NetworkTraffic();
    private final TrainTimings timings = new TrainTimings();
    private final TrainIndex index = new TrainIndex();
    private final TrainTickContext context = new TrainTickContext();

    private TrainRuntime(MinecraftServer server) {
        this.server = server;
        events.onFinishTick(context::clear);
        events.onShutdown(context::clear);
        events.onLogout(player -> context.invalidateRiders());
        events.onLogout(timings.history()::logout);
        if (physicsTick != null) {
            events.onLogout(player -> physicsLogout.accept(player, components.physics));
            events.onShutdown(() -> physicsShutdown.accept(components.physics));
        }
        events.seal();
    }

    private void violation(String operation) {
        if (!FMLEnvironment.production)
            throw new IllegalStateException("Train phase " + phase + ": " + operation);
        if (reported.add(phase)) LogUtils.getLogger().warn("Train phase {}: {}", phase, operation);
    }

    public static void expect(TrainPhase expected) {
        var runtime = current;
        if (runtime.phase != expected) runtime.violation("expected " + expected);
    }

    private void advance(TrainPhase expected, TrainPhase next) {
        expect(expected);
        phase = next;
    }

    public static void checkMotion() {
        var runtime = current;
        if (runtime.phase == TrainPhase.PREPARE || runtime.phase == TrainPhase.FINISH || runtime.phase == TrainPhase.STOPPING)
            runtime.violation("motion access");
    }

    // 同一刻多辆车可以反复进入，保存父阶段以支持嵌套回调。
    public static TrainPhase enterMovement(TrainPhase next) {
        if (next != TrainPhase.MOVEMENT && next != TrainPhase.TRAVEL)
            throw new IllegalArgumentException("Invalid movement phase " + next);
        var runtime = current;
        var previous = runtime.phase;
        if (previous.outsideCreate()) runtime.violation("unexpected Create movement");
        runtime.phase = next;
        return previous;
    }

    public static void leaveMovement(TrainPhase previous) {
        current.phase = previous;
    }

    public static NetworkTraffic traffic() {
        return current.traffic;
    }

    public static void broadcast(String event, Train train, CustomPacketPayload packet) {
        var runtime = current;
        runtime.traffic.track(packet);
        CatnipServices.NETWORK.sendToAllClients(packet);
        if (runtime.server != null) {
            runtime.traffic.broadcast(runtime.server.getTickCount(), event, train.id, runtime.server.getPlayerList().getPlayerCount());
        }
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

    // 由可选集成注册，普通专用服无需加载物理模组的类。
    public static void registerPhysics(BiConsumer<MinecraftServer, PhysicsDrivingComponents> tick,
                                       BiConsumer<ServerPlayer, PhysicsDrivingComponents> logout,
                                       Consumer<PhysicsDrivingComponents> shutdown) {
        physicsLogout = logout;
        physicsShutdown = shutdown;
        physicsTick = tick;
    }

    public static void start(ServerAboutToStartEvent event) {
        current = new TrainRuntime(event.getServer());
    }

    public static void stopping(ServerStoppingEvent event) {
        var runtime = current;
        if (runtime.server != event.getServer()) return;
        runtime.phase = TrainPhase.STOPPING;
        runtime.events.close();
    }

    public static void stop(ServerStoppedEvent event) {
        if (current.server != event.getServer()) return;
        try {
            current.events.close();
        } finally {
            current = new TrainRuntime(null);
        }
    }

    public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        var runtime = current;
        if (event.getEntity() instanceof ServerPlayer player && player.server == runtime.server)
            runtime.events.logout(player);
    }

    public static void ridersChanged(EntityMountEvent event) {
        var runtime = current;
        if (event.getEntityMounting() instanceof ServerPlayer player && player.server == runtime.server
            && runtime.onServer()) runtime.context.invalidateRiders();
    }

    public static void beforeTick(ServerTickEvent.Pre event) {
        var runtime = current;
        if (event.getServer() != runtime.server) return;
        runtime.advance(TrainPhase.IDLE, TrainPhase.PREPARE);
        try {
            runtime.traffic.configure(com.xkmxz.skyrail_on_call.config.Config.monitorNetwork());
            runtime.events.beginTick();
            runtime.index.beginTick(event.getServer().getTickCount());
            runtime.phase = TrainPhase.CREATE_TICK;
        } finally {
            if (runtime.phase == TrainPhase.PREPARE) runtime.phase = TrainPhase.IDLE;
        }
    }

    // 移动前的制动和碰撞拦截留在 Create 的列车钩子中。这里按原顺序推进移动后的系统。
    public static void afterTick(ServerTickEvent.Post event) {
        var runtime = current;
        var server = event.getServer();
        if (runtime.server != server) return;
        var context = runtime.context;
        var timings = runtime.timings;
        long start = System.nanoTime();
        try {
            runtime.advance(TrainPhase.CREATE_TICK, TrainPhase.INDEX);
            context.update(server);
            TrackConnections.tick(server.getTickCount());
            if (runtime.index.refresh()) runtime.components.clearBodies();
            runtime.index.releaseRetired(runtime.events::detach);
            start = timings.record(Stage.INDEX, start);
            runtime.advance(TrainPhase.INDEX, TrainPhase.TRAFFIC);
            runtime.components.safety.finishTick();
            start = timings.record(Stage.SAFETY, start);
            RailTraffic.cleanup(runtime.components.traffic);
            start = timings.record(Stage.TRAFFIC, start);
            runtime.advance(TrainPhase.TRAFFIC, TrainPhase.LIFECYCLE);
            TemporaryTrains.tick(context);
            start = timings.record(Stage.LIFECYCLE, start);
            runtime.lifecycle.dispatch(context.gameTime());
            start = timings.record(Stage.DISPATCH, start);
            runtime.advance(TrainPhase.LIFECYCLE, TrainPhase.NAVIGATION);
            NavigationTrips.tick(server, context.gameTime(), runtime.components.navigation);
            start = timings.record(Stage.NAVIGATION, start);
            runtime.advance(TrainPhase.NAVIGATION, TrainPhase.DRIVING);
            DriverCruise.tick(server, runtime.components.driving);
            start = timings.record(Stage.DRIVING, start);
            runtime.components.signals.finishTick(TrainRuntime::signalChanged);
            start = timings.record(Stage.SIGNAL, start);
            StationStops.tick(runtime.components.driving);
            start = timings.record(Stage.STATION, start);
            DriverCruise.finishTick(context, runtime.components.driving);
            start = timings.record(Stage.DRIVING, start);
            runtime.advance(TrainPhase.DRIVING, TrainPhase.PHYSICS);
            if (physicsTick != null) {
                physicsTick.accept(server, runtime.components.physics);
                timings.record(Stage.PHYSICS, start);
            }
        } finally {
            // 移动后的巡航和行程仍要遵守本刻制动，下一刻重新探测。
            runtime.phase = TrainPhase.FINISH;
            try {
                runtime.events.finishTick();
                timings.finishTick(runtime.index);
            } finally {
                runtime.phase = TrainPhase.IDLE;
            }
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
