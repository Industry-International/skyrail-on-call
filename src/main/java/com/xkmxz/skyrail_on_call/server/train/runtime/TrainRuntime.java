package com.xkmxz.skyrail_on_call.server.train.runtime;

import com.xkmxz.skyrail_on_call.config.Config;
import com.xkmxz.skyrail_on_call.config.Config.Performance;
import com.xkmxz.skyrail_on_call.server.menu.NavigationMenu;
import com.xkmxz.skyrail_on_call.train.monitor.MemoryHistory;

import com.mojang.logging.LogUtils;
import com.simibubi.create.content.trains.entity.Train;
import com.xkmxz.skyrail_on_call.server.train.component.JourneyComponents;
import com.xkmxz.skyrail_on_call.server.train.driving.DriverCruise;
import com.xkmxz.skyrail_on_call.server.train.journey.StationStops;
import com.xkmxz.skyrail_on_call.server.train.cache.CacheManager;
import com.xkmxz.skyrail_on_call.server.train.lifecycle.LifecycleComponents;
import com.xkmxz.skyrail_on_call.server.train.lifecycle.TemporaryTrains;
import com.xkmxz.skyrail_on_call.server.train.lifecycle.TrackConnections;
import com.xkmxz.skyrail_on_call.server.train.navigation.NavigationTrips;
import com.xkmxz.skyrail_on_call.server.train.navigation.RouteGeometryCache;
import com.xkmxz.skyrail_on_call.network.NetworkSession;
import com.xkmxz.skyrail_on_call.server.network.BroadcastScheduler;
import com.xkmxz.skyrail_on_call.server.network.NavigationScheduler;
import com.xkmxz.skyrail_on_call.server.train.navigation.PreviewScheduler;
import com.xkmxz.skyrail_on_call.server.train.network.TrainSyncQueue;
import com.xkmxz.skyrail_on_call.server.train.physics.PhysicsDrivingComponents;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainTimings.Stage;
import com.xkmxz.skyrail_on_call.server.train.traffic.RailTraffic;
import java.util.EnumSet;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.level.Level;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.event.entity.EntityMountEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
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
    private final CacheManager caches = new CacheManager(events);
    private final LifecycleComponents lifecycle = new LifecycleComponents(events, caches);
    private final RouteGeometryCache geometry = new RouteGeometryCache(caches);
    private boolean cacheStarted;
    private long tickStart;
    private boolean warmupPaused;
    private int healthyTicks;
    private final JourneyComponents components = new JourneyComponents(events);
    private final Map<ServerGamePacketListenerImpl, NetworkSession> sessions = new IdentityHashMap<>();
    private final NetworkTraffic traffic = new NetworkTraffic();
    private final TrainTimings timings = new TrainTimings();
    private final MemoryHistory memory = new MemoryHistory();
    private final DebugHistory debug = new DebugHistory();
    private final TrainIndex index = new TrainIndex();
    private final NavigationScheduler navigationScheduler;
    private final PreviewScheduler previewScheduler;
    private final TrainSyncQueue syncQueue;
    private final TrainChanges changes;
    private final TrainTickContext context = new TrainTickContext();

    private TrainRuntime(MinecraftServer server) {
        this.server = server;
        events.onShutdown(geometry::clearPreload);
        events.onShutdown(caches::close);
        events.onFinishTick(context::clear);
        events.onShutdown(context::clear);
        events.onLogout(player -> context.invalidateRiders());
        events.onLogout(player -> sessions.remove(player.connection));
        events.onShutdown(sessions::clear);
        if (physicsTick != null) {
            events.onLogout(player -> physicsLogout.accept(player, components.physics));
            events.onShutdown(() -> physicsShutdown.accept(components.physics));
        }
        var broadcasts = new BroadcastScheduler(server, traffic, events);
        syncQueue = new TrainSyncQueue(server, events, broadcasts);
        navigationScheduler = new NavigationScheduler(server, traffic.diagnostics, events);
        previewScheduler = new PreviewScheduler(events);
        changes = new TrainChanges(index, components, syncQueue);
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

    private final com.xkmxz.skyrail_on_call.server.train.navigation.PreviewCache.Store previews =
        new com.xkmxz.skyrail_on_call.server.train.navigation.PreviewCache.Store(caches);

    public static com.xkmxz.skyrail_on_call.server.train.navigation.PreviewCache.Store previews() {
        return current.previews;
    }

    public static java.util.Map<String, Long> cacheMetrics() {
        var values = current.caches.metrics();
        current.lifecycle.metrics(values);
        values.put("bodies", components().bodyStatistics().queries());
        values.put("signals", (long) components().signals.size());
        values.put("traffic", (long) components().traffic.dispatched().size());
        return values;
    }

    public static CacheManager caches() {
        return current.caches;
    }

    public static RouteGeometryCache geometry() {
        return current.geometry;
    }

    public static NavigationScheduler navigationScheduler() {
        return current.navigationScheduler;
    }

    public static PreviewScheduler previewScheduler() {
        return current.previewScheduler;
    }

    public static TrainSyncQueue syncQueue() {
        return current.syncQueue;
    }

    public static NetworkTraffic traffic() {
        return current.traffic;
    }

    public static NetworkSession session(ServerPlayer player) {
        return current.sessions.computeIfAbsent(player.connection, NetworkSession::new);
    }

    public static TrainTimings timings() {
        return current.timings;
    }

    public static DebugHistory debug() {
        return current.debug;
    }

    public static MemoryHistory memory() {
        return current.memory;
    }

    private void sampleMemory() {
        if (memory.waitingForInterval()) return;
        int previews = 0;
        for (var player : server.getPlayerList().getPlayers()) {
            if (player.containerMenu instanceof NavigationMenu menu)
                previews += menu.previewCacheSize();
        }
        memory.record(index.statistics().trains(), previews, timings.history().size());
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

    public static synchronized void start(ServerAboutToStartEvent event) {
        if (current.server == event.getServer()) return;
        try {
            if (current.server != null) current.shutdown();
        } catch (RuntimeException failure) {
            LogUtils.getLogger().warn("Could not fully release previous train runtime", failure);
        }
        com.xkmxz.skyrail_on_call.config.ConfigHistory.beginSession();
        current = new TrainRuntime(event.getServer());
    }

    private void shutdown() {
        if (phase == TrainPhase.STOPPING) return;
        phase = TrainPhase.STOPPING;
        com.xkmxz.skyrail_on_call.config.ConfigHistory.endSession();
        try {
            events.close();
        } finally {
            Config.releaseTick();
        }
    }

    public static synchronized void stopping(ServerStoppingEvent event) {
        if (current.server == event.getServer()) current.shutdown();
    }

    public static synchronized void stop(ServerStoppedEvent event) {
        if (current.server != event.getServer()) return;
        try {
            current.shutdown();
        } finally {
            current = new TrainRuntime(null);
            com.xkmxz.skyrail_on_call.config.ConfigHistory.beginSession();
        }
    }

    public static void unload(LevelEvent.Unload event) {
        var runtime = current;
        if (event.getLevel() instanceof ServerLevel level && level.getServer() == runtime.server) {
            runtime.events.unload(level);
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
        runtime.tickStart = System.nanoTime();
        try {
            boolean updated = Config.publishTick();
            runtime.traffic.configure(Config.monitorNetwork());
            runtime.traffic.diagnostics.configure(Config.runtime(Config.DIAGNOSTICS_ENABLED));
            runtime.timings.previews.configure(Config.monitorPreviews());
            if (updated) {
                runtime.traffic.estimator.configure();
                runtime.timings.history().configure(System.nanoTime());
                runtime.healthyTicks = 0;
            }
            runtime.events.beginTick();
            if (!runtime.cacheStarted) {
                runtime.caches.bind(event.getServer());
                runtime.cacheStarted = true;
            }
            runtime.geometry.expirePreload(event.getServer().getTickCount());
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
            runtime.components.signals.beginSearchTick(Performance.SIGNAL_SEARCH.get(), Performance.REVIEW.get());
            TemporaryTrains.tick(context);
            start = timings.record(Stage.LIFECYCLE, start);
            runtime.lifecycle.dispatch(context.gameTime());
            start = timings.record(Stage.DISPATCH, start);
            runtime.advance(TrainPhase.LIFECYCLE, TrainPhase.NAVIGATION);
            NavigationTrips.tick(server, context.gameTime(), runtime.components.navigation);
            timings.record(Stage.NAVIGATION, start);
            runtime.previewScheduler.tick();
            start = System.nanoTime();
            runtime.advance(TrainPhase.NAVIGATION, TrainPhase.DRIVING);
            DriverCruise.tick(server, runtime.components.driving);
            start = timings.record(Stage.DRIVING, start);
            runtime.components.signals.finishTick(train -> changed(train, TrainChange.SIGNAL));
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
            runtime.updateWarmupLoad(server);
            runtime.lifecycle.warmup(server);
        } finally {
            // 移动后的巡航和行程仍要遵守本刻制动，下一刻重新探测。
            runtime.phase = TrainPhase.FINISH;
            try {
                runtime.events.finishTick();
                timings.finishTick(runtime.index);
                runtime.sampleMemory();
            } finally {
                runtime.phase = TrainPhase.IDLE;
            }
        }
    }

    private void updateWarmupLoad(MinecraftServer server) {
        if (overloaded(server) || !warmupPaused) return;
        long resume = Math.min(Performance.WARMUP_RESUME_MS.get(), Performance.WARMUP_MS.get() - 1) * 1_000_000L;
        if (server.getAverageTickTimeNanos() > resume || System.nanoTime() - tickStart > resume) {
            healthyTicks = 0;
        } else if (++healthyTicks >= Performance.WARMUP_HEALTHY.get()) {
            warmupPaused = false;
            healthyTicks = 0;
        }
    }

    private boolean overloaded(MinecraftServer server) {
        long threshold = Math.min(Performance.WARMUP_MS.get() * 1_000_000L,
            server.tickRateManager().nanosecondsPerTick() * 9 / 10);
        if (server.getAverageTickTimeNanos() < threshold && System.nanoTime() - tickStart < threshold) return false;
        warmupPaused = true;
        healthyTicks = 0;
        return true;
    }

    public static boolean warmupAllowed(MinecraftServer server) {
        return !current.warmupPaused && !current.overloaded(server);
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
        runtime.changes.registryChanged(id);
    }

    public static void changed(Train train, TrainChange change) {
        var runtime = current;
        if (train != null && runtime.onServer()) runtime.changes.changed(train, change, null);
    }

    public static void ownerChanged(Train train, UUID previousOwner) {
        var runtime = current;
        if (runtime.onServer()) runtime.changes.changed(train, TrainChange.OWNER, previousOwner);
    }

    public static void moved(Train train, ResourceKey<Level> dimension) {
        var runtime = current;
        if (runtime.onServer()) runtime.changes.moved(train, dimension);
    }
}
