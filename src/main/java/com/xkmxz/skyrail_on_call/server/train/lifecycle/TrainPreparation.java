package com.xkmxz.skyrail_on_call.server.train.lifecycle;

import com.mojang.logging.LogUtils;
import com.simibubi.create.content.trains.entity.Train;
import com.simibubi.create.content.trains.entity.CarriageContraption;
import net.minecraft.core.BlockPos;
import java.util.Iterator;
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
    private final Map<CacheKey, Lookup> lookups = new HashMap<>();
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

    private long joins;
    private long overruns;
    private long maxOverrun;

    void metrics(Map<String, Long> values) {
        values.put("carJoins", joins);
        values.put("carOverruns", overruns);
        values.put("carMaxOverUs", maxOverrun / 1000);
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
                request.release();
                request.complete.accept(result);
            }
            long excess = System.nanoTime() - deadline;
            if (excess > 0) {
                overruns++;
                maxOverrun = Math.max(maxOverrun, excess);
            }
        }
    }

    void unload(ServerLevel level) {
        cache.invalidateIf(key -> key.level == level);
        var cancelled = new ArrayList<Request>();
        var iterator = requests.iterator();
        while (iterator.hasNext()) {
            var request = iterator.next();
            if (request.level != level) continue;
            iterator.remove();
            request.release();
            cancelled.add(request);
        }
        for (var request : cancelled) request.complete.accept(failure("spawn_cancelled"));
    }

    void close() {
        for (var request : requests) request.copies.forEach(copy -> copy.cancel(false));
        lookups.values().forEach(Lookup::cancel);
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

    private final class Lookup {
        final CacheKey key;
        int users;
        long lastAdvance = -1;
        CompletableFuture<CarriageDiskCache.Lookup> disk;
        CompletableFuture<TemplateContraptions.Snapshot> validationCopy;
        CarriageContraption restored;
        Iterator<BlockPos> blocks;
        TemplateContraptions.Snapshot result;
        boolean rebuild;

        Lookup(CacheKey key) {
            this.key = key;
        }

        void cancel() {
            if (disk != null) disk.cancel(false);
            if (validationCopy != null) validationCopy.cancel(false);
        }

        void advance(long deadline) {
            if (result != null || lastAdvance == budget.tick() || System.nanoTime() >= deadline) return;
            lastAdvance = budget.tick();
            if (disk == null) {
                var empty = new CarriageDiskCache.Lookup(null, null);
                if (Performance.CARRIAGE_FILES.get() == 0) {
                    disk = CompletableFuture.completedFuture(empty);
                } else {
                    var input = CarriageDiskCache.input(key.level, key.blueprint, key.forward);
                    disk = caches.readCarriage(session -> CarriageDiskCache.load(input, session), empty);
                    return;
                }
            }
            if (!disk.isDone()) return;
            var entry = disk.join();
            if (!rebuild && entry.snapshot() != null) {
                try {
                    if (!validate(entry.snapshot(), deadline)) return;
                    caches.carriageResult(true);
                    result = entry.snapshot();
                    cache.put(key, result);
                } catch (RuntimeException error) {
                    LogUtils.getLogger().debug("Rebuilding invalid carriage cache {}", entry.file(), error);
                    rebuild = true;
                }
                restored = null;
                validationCopy = null;
                return;
            }
            if (System.nanoTime() >= deadline) return;
            var fresh = TemplateContraptions.snapshot(key.blueprint, key.level, key.forward);
            result = fresh;
            cache.put(key, fresh);
            if (entry.file() != null) {
                caches.carriageResult(false);
                caches.writeCarriage(session -> CarriageDiskCache.save(entry.file(), fresh, session), entry.file());
            }
        }

        private boolean validate(TemplateContraptions.Snapshot saved, long deadline) {
            if (validationCopy == null) {
                validationCopy = CompletableFuture.supplyAsync(saved::copy, workers());
                return false;
            }
            if (!validationCopy.isDone() || System.nanoTime() >= deadline) return false;
            if (restored == null) {
                restored = validationCopy.join().restore(key.level);
                var body = restored.getBlocks();
                if (body.size() != key.blueprint.blocks().size() + 2 || !body.containsKey(BlockPos.ZERO)
                    || !body.containsKey(BlockPos.ZERO.relative(FORWARD, -key.blueprint.bogeySpacing()))) {
                    throw new IllegalStateException("Invalid carriage layout");
                }
                blocks = key.blueprint.blocks().iterator();
            }
            while (blocks.hasNext()) {
                if (System.nanoTime() >= deadline) return false;
                if (!restored.getBlocks().containsKey(TrainTemplate.orient(blocks.next(), FORWARD)))
                    throw new IllegalStateException("Missing carriage block");
            }
            return true;
        }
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
            if (!queueCopies(deadline) || System.nanoTime() >= deadline) return null;
            if (train == null) {
                if (station != null && budget.deferPreparation()) return null;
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

            if (station != null && budget.deferPreparation()) return null;
            if (TrainRuntime.syncQueue().broadcasts().deferSpawn(train)) return null;
            var current = resolve.get();
            if (current == null || !sameWheels(placement, current)) return failure("invalid_track");
            String status = TemporaryTrains.checkPlacement(level, current, train);
            if (!"called".equals(status)) return failure(status);
            return TemporaryTrains.register(level, train, station, journey.get(), series);
        }

        private Lookup lookup;

        private void release() {
            releaseLookup();
            copies.forEach(copy -> copy.cancel(false));
            if (train != null) TrainRuntime.syncQueue().broadcasts().finishPreparation(train);
        }

        private void releaseLookup() {
            if (lookup == null) return;
            if (--lookup.users == 0) {
                lookups.remove(lookup.key, lookup);
                lookup.cancel();
            }
            lookup = null;
        }

        private boolean queueCopies(long deadline) {
            while (copies.size() < formation.size()) {
                if (System.nanoTime() >= deadline) return false;
                if (lookup == null) {
                    var key = new CacheKey(level, formation.get(copies.size()), FORWARD);
                    var snapshot = cache.get(key);
                    if (snapshot != null) {
                        copies.add(CompletableFuture.supplyAsync(snapshot::copy, workers()));
                        continue;
                    }
                    lookup = lookups.computeIfAbsent(key, Lookup::new);
                    if (lookup.users++ > 0) joins++;
                }
                lookup.advance(deadline);
                if (lookup.result == null) return false;
                copies.add(CompletableFuture.supplyAsync(lookup.result::copy, workers()));
                releaseLookup();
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
