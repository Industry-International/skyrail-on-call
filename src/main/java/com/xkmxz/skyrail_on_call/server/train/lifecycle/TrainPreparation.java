package com.xkmxz.skyrail_on_call.server.train.lifecycle;

import com.mojang.logging.LogUtils;
import com.simibubi.create.content.trains.entity.Train;
import com.xkmxz.skyrail_on_call.config.Config.Performance;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainRuntime;
import com.xkmxz.skyrail_on_call.train.state.JourneyState;
import com.xkmxz.skyrail_on_call.train.template.TrainSeries;
import com.xkmxz.skyrail_on_call.train.template.TrainTemplate;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import com.xkmxz.skyrail_on_call.server.train.cache.CacheManager;
import com.xkmxz.skyrail_on_call.server.train.cache.MemoryCache;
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
    private final ArrayDeque<Request> requests = new ArrayDeque<>();
    private final MemoryCache<CacheKey, TemplateContraptions.Snapshot> cache;
    private final CacheManager caches;
    private final Map<CacheKey, CompletableFuture<CarriageDiskCache.Lookup>> lookups = new HashMap<>();
    private ExecutorService workers;
    private final DispatchBudget budget;

    TrainPreparation(DispatchBudget budget, CacheManager caches) {
        this.caches = caches;
        cache = caches.register("templates", Performance.SNAPSHOTS::get, Long.MAX_VALUE, value -> 1);
        this.budget = budget;
    }

    // A reloaded blueprint has a new structure instance, even if it retains its ID.
    private record CacheKey(ServerLevel level, TrainTemplate blueprint, Direction forward) {}

    boolean queue(ServerLevel level, ServerPlayer player, BooleanSupplier active, List<TrainTemplate> formation,
                         Supplier<TrainPlacement> resolve, GlobalPos station, Supplier<JourneyState> journey,
                         TrainSeries series, Consumer<TemporaryTrains.SpawnResult> complete) {
        if (requests.size() >= Performance.PREPARATIONS.get()) {
            return false;
        }
        requests.add(new Request(level, player, active, formation, resolve, station, journey, series, complete));
        return true;
    }

    void tick() {
        if (requests.isEmpty()) return;
        long deadline = System.nanoTime() + Performance.BUDGET.get() * 1_000_000L;
        int turns = requests.size();
        while (turns-- > 0 && System.nanoTime() < deadline) {
            Request request = requests.removeFirst();
            TemporaryTrains.SpawnResult result;
            try {
                result = request.active.getAsBoolean() ? request.step(deadline) : failure("spawn_cancelled");
            } catch (RuntimeException error) {
                LogUtils.getLogger().error("Could not prepare train {}", request.series.id(), error);
                result = failure("spawn_failed");
            }
            if (result == null) {
                requests.addLast(request);
            } else {
                if (request.train != null) TrainRuntime.syncQueue().broadcasts().finishPreparation(request.train);
                request.copies.forEach(copy -> copy.cancel(false));
                request.complete.accept(result);
            }
        }
    }

    void close() {
        for (var request : requests) request.copies.forEach(copy -> copy.cancel(false));
        lookups.values().forEach(lookup -> lookup.cancel(false));
        requests.clear();
        cache.clear();
        lookups.clear();
        if (workers != null) {
            workers.shutdownNow();
            workers = null;
        }
    }

    private ExecutorService workers() {
        if (workers == null) {
            workers = Executors.newFixedThreadPool(2, Thread.ofPlatform().daemon().name("Skyrail blueprint ", 1).factory());
        }
        return workers;
    }

    private static TemporaryTrains.SpawnResult failure(String status) {
        return new TemporaryTrains.SpawnResult(status, null);
    }

    private final class Request {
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
                if (station != null && !budget.prepare()) return null;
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

            if (station != null && !budget.prepare()) return null;
            if (TrainRuntime.syncQueue().broadcasts().deferSpawn(train)) return null;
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
                var snapshot = cache.get(key);
                if (snapshot != null) {
                    copies.add(CompletableFuture.supplyAsync(snapshot::copy, workers()));
                    continue;
                }
                var lookup = lookups.get(key);
                if (lookup == null) {
                    if (lookups.size() >= Performance.PREPARATIONS.get()) {
                        lookups.values().removeIf(CompletableFuture::isDone);
                        if (lookups.size() >= Performance.PREPARATIONS.get()) return false;
                    }
                    var input = CarriageDiskCache.input(level, blueprint, FORWARD);
                    lookups.put(key, caches.readCarriage(() -> CarriageDiskCache.load(input),
                        new CarriageDiskCache.Lookup(null, null)));
                    return false;
                }
                if (!lookup.isDone()) return false;
                lookups.remove(key);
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
                        caches.carriageResult(true);
                        cache.put(key, saved);
                        continue;
                    } catch (RuntimeException error) {
                        LogUtils.getLogger().debug("Rebuilding invalid carriage cache {}", entry.file(), error);
                    }
                }
                if (entry.file() != null) caches.carriageResult(false);
                var fresh = TemplateContraptions.snapshot(blueprint, level, FORWARD);
                cache.put(key, fresh);
                if (entry.file() != null) {
                    caches.writeCarriage(() -> CarriageDiskCache.save(entry.file(), fresh), entry.file().getParent());
                }
                return false;
            }
            return true;
        }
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
}
