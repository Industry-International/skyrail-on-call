package com.xkmxz.skyrail_on_call.server.train.lifecycle;

import com.mojang.logging.LogUtils;
import com.simibubi.create.content.trains.entity.Train;
import com.xkmxz.skyrail_on_call.config.Config.Performance;
import com.xkmxz.skyrail_on_call.train.state.JourneyState;
import com.xkmxz.skyrail_on_call.train.template.TrainSeries;
import com.xkmxz.skyrail_on_call.train.template.TrainTemplate;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

final class TrainPreparation {
    private static final Direction FORWARD = Direction.EAST;
    private static final ArrayDeque<Request> REQUESTS = new ArrayDeque<>();
    private static final LinkedHashMap<CacheKey, TemplateContraptions.Snapshot> CACHE =
        new LinkedHashMap<>(16, 0.75f, true);
    private static final Map<CacheKey, CompletableFuture<CarriageDiskCache.Lookup>> LOOKUPS = new HashMap<>();
    private static ExecutorService workers;

    // A reloaded blueprint has a new structure instance, even if it retains its ID.
    private record CacheKey(ServerLevel level, TrainTemplate blueprint, Direction forward) {}

    static boolean queue(ServerLevel level, ServerPlayer player, BooleanSupplier active, List<TrainTemplate> formation,
                         Supplier<TrainPlacement> resolve, GlobalPos station, Supplier<JourneyState> journey,
                         TrainSeries series, Consumer<TemporaryTrains.SpawnResult> complete) {
        if (REQUESTS.size() >= Performance.PREPARATIONS.get()) {
            return false;
        }
        REQUESTS.add(new Request(level, player, active, formation, resolve, station, journey, series, complete));
        return true;
    }

    static void tick() {
        trimCache();
        if (REQUESTS.isEmpty()) return;
        long deadline = System.nanoTime() + Performance.BUDGET.get() * 1_000_000L;
        int turns = REQUESTS.size();
        while (turns-- > 0 && System.nanoTime() < deadline) {
            Request request = REQUESTS.removeFirst();
            TemporaryTrains.SpawnResult result;
            try {
                result = request.active.getAsBoolean() ? request.step(deadline) : failure("spawn_cancelled");
            } catch (RuntimeException error) {
                LogUtils.getLogger().error("Could not prepare train {}", request.series.id(), error);
                result = failure("spawn_failed");
            }
            if (result == null) {
                REQUESTS.addLast(request);
            } else {
                request.copies.forEach(copy -> copy.cancel(false));
                request.complete.accept(result);
            }
        }
    }

    static void reset() {
        REQUESTS.clear();
        CACHE.clear();
        LOOKUPS.clear();
        if (workers != null) {
            workers.shutdownNow();
            workers = null;
        }
    }

    private static ExecutorService workers() {
        if (workers == null) {
            workers = Executors.newFixedThreadPool(2, Thread.ofPlatform().daemon().name("Skyrail blueprint ", 1).factory());
        }
        return workers;
    }

    private static TemporaryTrains.SpawnResult failure(String status) {
        return new TemporaryTrains.SpawnResult(status, null);
    }

    private static final class Request {
        private final ServerLevel level;
        private final ServerPlayer player;
        private final BooleanSupplier active;
        private final List<TrainTemplate> formation;
        private final Supplier<TrainPlacement> resolve;
        private final GlobalPos station;
        private final Supplier<JourneyState> journey;
        private final TrainSeries series;
        private final Consumer<TemporaryTrains.SpawnResult> complete;
        private final List<CompletableFuture<TemplateContraptions.Snapshot>> copies = new ArrayList<>();
        private TrainPlacement placement;
        private Train train;
        private int attached;
        private int soundOffset;

        Request(ServerLevel level, ServerPlayer player, BooleanSupplier active, List<TrainTemplate> formation,
                Supplier<TrainPlacement> resolve, GlobalPos station, Supplier<JourneyState> journey,
                TrainSeries series, Consumer<TemporaryTrains.SpawnResult> complete) {
            this.level = level;
            this.player = player;
            this.active = active;
            this.formation = formation;
            this.resolve = resolve;
            this.station = station;
            this.journey = journey;
            this.series = series;
            this.complete = complete;
        }

        TemporaryTrains.SpawnResult step(long deadline) {
            if (!queueCopies()) return null;
            if (train == null) {
                placement = resolve.get();
                if (placement == null) return failure("invalid_track");
                train = TemporaryTrains.probe(player, placement);
                String status = TemporaryTrains.checkPlacement(level, placement, train);
                if (!"called".equals(status)) return failure(status);
            }
            while (attached < formation.size() && System.nanoTime() < deadline) {
                var next = copies.get(attached);
                if (!next.isDone()) return null;
                var body = next.join().restore(level);
                body.setSoundQueueOffset(soundOffset);
                train.carriages.get(attached).setContraption(level, body);
                soundOffset += formation.get(attached).bogeySpacing();
                if (attached < placement.carriageSpacing().size()) {
                    soundOffset += placement.carriageSpacing().get(attached);
                }
                attached++;
            }
            if (attached < formation.size() || System.nanoTime() >= deadline) return null;

            var current = resolve.get();
            if (current == null || !sameWheels(placement, current)) return failure("invalid_track");
            String status = TemporaryTrains.checkPlacement(level, current, train);
            if (!"called".equals(status)) return failure(status);
            return TemporaryTrains.register(level, train, station, journey.get(), series);
        }

        private boolean queueCopies() {
            // Queue the cached copies together so the workers can overlap them.
            // At most one cache miss runs its Create assembly per request per tick.
            while (copies.size() < formation.size()) {
                var blueprint = formation.get(copies.size());
                var key = new CacheKey(level, blueprint, FORWARD);
                var snapshot = CACHE.get(key);
                if (snapshot != null) {
                    copies.add(CompletableFuture.supplyAsync(snapshot::copy, workers()));
                    continue;
                }
                var lookup = LOOKUPS.get(key);
                if (lookup == null) {
                    if (LOOKUPS.size() >= Performance.PREPARATIONS.get()) {
                        LOOKUPS.values().removeIf(CompletableFuture::isDone);
                        if (LOOKUPS.size() >= Performance.PREPARATIONS.get()) return false;
                    }
                    var input = CarriageDiskCache.input(level, blueprint, FORWARD);
                    LOOKUPS.put(key, CompletableFuture.supplyAsync(() -> CarriageDiskCache.load(input), workers()));
                    return false;
                }
                if (!lookup.isDone()) return false;
                LOOKUPS.remove(key);
                var entry = lookup.join();
                if (entry.snapshot() != null) {
                    // Validate the disk payload once before sharing it with the in-memory cache.
                    try {
                        var saved = entry.snapshot();
                        var restored = saved.copy().restore(level);
                        if (restored.getBlocks().size() != blueprint.blocks().size() + 2
                            || !blueprint.blocks().stream().allMatch(pos ->
                                restored.getBlocks().containsKey(TrainTemplate.orient(pos, FORWARD)))
                            || !restored.getBlocks().containsKey(net.minecraft.core.BlockPos.ZERO)
                            || !restored.getBlocks().containsKey(net.minecraft.core.BlockPos.ZERO.relative(FORWARD, -blueprint.bogeySpacing()))) {
                            throw new IllegalStateException("Cached carriage does not match its blueprint");
                        }
                        remember(key, saved);
                        continue;
                    } catch (RuntimeException error) {
                        LogUtils.getLogger().debug("Rebuilding invalid carriage cache {}", entry.file(), error);
                    }
                }
                var fresh = TemplateContraptions.snapshot(blueprint, level, FORWARD);
                remember(key, fresh);
                // 共享线程池由 reset() 统一关闭。
                //noinspection resource
                workers().execute(() -> CarriageDiskCache.save(entry.file(), fresh));
                return false;
            }
            return true;
        }
    }

    private static void remember(CacheKey key, TemplateContraptions.Snapshot snapshot) {
        CACHE.put(key, snapshot);
        trimCache();
    }

    private static void trimCache() {
        int limit = Performance.SNAPSHOTS.get();
        while (CACHE.size() > limit) CACHE.pollFirstEntry();
    }

    private static boolean sameWheels(TrainPlacement old, TrainPlacement current) {
        if (old.graph() != current.graph()) return false;
        for (int index = 0; index < old.units().size(); index++) {
            var before = old.units().get(index).wheels();
            var after = current.units().get(index).wheels();
            for (int wheel = 0; wheel < before.size(); wheel++) {
                var a = before.get(wheel);
                var b = after.get(wheel);
                if (a.edge != b.edge || a.node1 != b.node1 || a.node2 != b.node2
                    || a.position != b.position || a.upsideDown != b.upsideDown) return false;
            }
        }
        return true;
    }

    private TrainPreparation() {}
}
