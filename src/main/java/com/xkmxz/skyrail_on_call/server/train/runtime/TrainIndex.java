package com.xkmxz.skyrail_on_call.server.train.runtime;

import com.simibubi.create.Create;
import com.simibubi.create.content.trains.entity.Train;
import com.xkmxz.skyrail_on_call.server.train.journey.JourneyComponents;
import com.xkmxz.skyrail_on_call.server.train.journey.SignalControl;
import com.xkmxz.skyrail_on_call.server.train.journey.TrainSafety;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.GlobalPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

public final class TrainIndex {
    private static final int VERIFY_INTERVAL = 200;
    private final Map<UUID, TrainState> states = new HashMap<>();
    private final Set<Train> retired = new HashSet<>();
    private final Set<Train> protectionChanges = new HashSet<>();
    private final Set<Train> protectedCandidates = new HashSet<>();
    private final Set<Train> protectedView = Collections.unmodifiableSet(protectedCandidates);
    private final Map<Train, Integer> order = new HashMap<>();
    private final Bucket claimed = new Bucket();
    private final Map<UUID, Bucket> owners = new HashMap<>();
    private final Bucket waiting = new Bucket();
    private final Bucket temporary = new Bucket();
    private final Map<GlobalPos, Bucket> stations = new HashMap<>();
    private final Map<ResourceKey<Level>, Bucket> dimensions = new HashMap<>();
    private Map<UUID, Train> registry;
    private boolean verify = true;
    private int generation;
    private long rebuilds;
    private long updates;
    private long protectionChecks;
    private long visited;

    // 只有注册表结构变化才需要重新获取 Create 的等距裁决顺序。
    public int rank(Train train) {
        if (order.isEmpty()) {
            for (var entry : registry.values()) order.put(entry, order.size());
            visited += registry.size();
        }
        return order.getOrDefault(train, Integer.MAX_VALUE);
    }

    private final class Bucket {
        final Set<Train> members = new HashSet<>();
        private List<Train> snapshot;
        private int version;

        void include(Train train, boolean present) {
            if (present ? members.add(train) : members.remove(train)) snapshot = null;
        }

        List<Train> ordered() {
            if (snapshot == null || version != generation) {
                var sorted = new ArrayList<>(members);
                sorted.sort(Comparator.comparingInt(TrainIndex.this::rank));
                snapshot = List.copyOf(sorted);
                version = generation;
            }
            return snapshot;
        }
    }

    void beginTick(int tick) {
        if (tick % VERIFY_INTERVAL == 0) verify = true;
    }

    void protectionChanged(Train train) {
        if (train != null && registry != null && registry.get(train.id) == train) protectionChanges.add(train);
    }

    void moved(Train train) {
        if (dimensions.isEmpty() || !temporary.members.contains(train)) return;
        for (var entry : dimensions.entrySet()) {
            entry.getValue().include(train, present(train, entry.getKey()));
        }
    }

    private static boolean present(Train train, ResourceKey<Level> dimension) {
        for (var car : train.carriages) {
            if (car.getDimensionalIfPresent(dimension) != null) return true;
            var point = car.getLeadingPoint();
            if (point.node1 != null && dimension.equals(point.node1.getLocation().getDimension())) return true;
        }
        return false;
    }

    Train indexed(UUID id) {
        var state = states.get(id);
        return state == null ? null : state.train();
    }

    void changed(UUID id) {
        if (registry == null || registry != Create.RAILWAYS.trains) return;
        var previous = states.get(id);
        var train = registry.get(id);
        var state = train == null ? null : TrainState.capture(train, previous);
        if (state == previous) return;
        updates++;
        if (previous == null || previous.train() != train) {
            order.clear();
            generation++;
            if (previous != null) {
                var old = previous.train();
                retired.add(old);
                waiting.include(old, false);
                protectionChanges.remove(old);
                protectedCandidates.remove(old);
            }
            protectionChanged(train);
        }
        if (previous != null && previous.claimant() != null) {
            claimed.include(previous.train(), false);
            var owner = owners.get(previous.claimant());
            owner.include(previous.train(), false);
            if (owner.members.isEmpty()) owners.remove(previous.claimant());
        }
        if (previous != null && previous.temporary()) {
            var old = previous.train();
            temporary.include(old, false);
            for (var bucket : dimensions.values()) bucket.include(old, false);
            var station = previous.station();
            if (station != null) {
                var bucket = stations.get(station);
                bucket.include(old, false);
                if (bucket.members.isEmpty()) stations.remove(station);
            }
        }
        if (state == null) {
            states.remove(id);
            return;
        }
        states.put(id, state);
        if (state.claimant() != null) {
            claimed.include(train, true);
            owners.computeIfAbsent(state.claimant(), key -> new Bucket()).include(train, true);
        }
        if (!state.temporary()) return;
        temporary.include(train, true);
        moved(train);
        if (state.station() != null) stations.computeIfAbsent(state.station(), key -> new Bucket()).include(train, true);
    }

    void releaseRetired(JourneyComponents components) {
        if (retired.isEmpty()) return;
        for (var train : retired) {
            if (registry.get(train.id) != train) components.detach(train);
        }
        retired.clear();
    }

    boolean refresh() {
        var trains = Create.RAILWAYS.trains;
        if (trains == null || !verify && trains == registry && trains.size() == states.size()) return false;
        registry = trains;
        order.clear();
        generation++;
        dimensions.clear();
        for (var id : List.copyOf(states.keySet())) {
            if (!trains.containsKey(id)) changed(id);
        }
        for (var train : trains.values()) {
            changed(train.id);
            signalChanged(train);
            protectionChanged(train);
        }
        verify = false;
        rebuilds++;
        visited += trains.size();
        return true;
    }

    void signalChanged(Train train) {
        if (registry != null && registry.get(train.id) == train) {
            waiting.include(train, SignalControl.hasWaitCandidate(train));
        }
    }

    public List<Train> waiting() {
        return waiting.ordered();
    }

    public List<Train> claimedBy(UUID owner) {
        var bucket = owner == null ? claimed : owners.get(owner);
        return bucket == null ? List.of() : bucket.ordered();
    }

    public List<Train> temporary() {
        return temporary.ordered();
    }

    public List<Train> atStation(GlobalPos station) {
        var bucket = stations.get(station);
        return bucket == null ? List.of() : bucket.ordered();
    }

    public List<Train> inDimension(ResourceKey<Level> dimension) {
        var bucket = dimensions.get(dimension);
        if (bucket == null) {
            bucket = new Bucket();
            for (var train : temporary.members) bucket.include(train, present(train, dimension));
            dimensions.put(dimension, bucket);
        }
        return bucket.ordered();
    }

    public Set<Train> protectedCandidates() {
        if (!protectionChanges.isEmpty()) {
            for (var train : protectionChanges) {
                if (registry.get(train.id) == train && TrainSafety.hasProtectionSource(train)) {
                    protectedCandidates.add(train);
                } else {
                    protectedCandidates.remove(train);
                }
            }
            protectionChecks += protectionChanges.size();
            protectionChanges.clear();
        }
        return protectedView;
    }

    public record Statistics(int trains, int temporary, long rebuilds, long updates, long protectionChecks, long visited) {}

    public Statistics statistics() {
        return new Statistics(states.size(), temporary.members.size(), rebuilds, updates, protectionChecks, visited);
    }
}
