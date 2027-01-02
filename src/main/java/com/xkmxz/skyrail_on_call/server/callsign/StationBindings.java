package com.xkmxz.skyrail_on_call.server.callsign;

import static com.xkmxz.skyrail_on_call.server.train.lifecycle.LoadedChunks.hasLoadedChunk;

import com.simibubi.create.Create;
import com.simibubi.create.content.trains.graph.EdgePointType;
import com.simibubi.create.content.trains.graph.TrackGraph;
import com.simibubi.create.content.trains.station.GlobalStation;
import com.simibubi.create.content.trains.station.StationBlockEntity;
import com.xkmxz.skyrail_on_call.block.entity.CallSignEntity;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

/** 每个维度独立保存。区块卸载只清理巡航索引，方块被替换才解除绑定。 */
public final class StationBindings extends SavedData {
    private static final Factory<StationBindings> FACTORY =
        new Factory<>(StationBindings::new, StationBindings::load, null);
    private final Map<BlockPos, Link> signs = new HashMap<>();
    private final Map<BlockPos, Link> platforms = new HashMap<>();
    private final Map<UUID, Link> ids = new HashMap<>();
    private final Map<UUID, BoundName> names = new HashMap<>();

    private record BoundName(Component text, @Nullable String pending) {}

    private final Map<UUID, UUID> graphIds = new HashMap<>();

    public TrackGraph graph(Link link) {
        var networks = Create.RAILWAYS.trackNetworks;
        var id = graphIds.get(link.id);
        var cached = id == null ? null : networks.get(id);
        if (cached != null && link.station(cached) != null) return cached;
        for (var graph : networks.values()) {
            if (link.station(graph) != null) {
                graphIds.put(link.id, graph.id);
                return graph;
            }
        }
        return null;
    }

    public record Link(BlockPos sign, BlockPos platform, UUID id, BlockPos track, @Nullable BlockPos original) {
        public GlobalStation station(TrackGraph graph) {
            var station = graph.getPoint(EdgePointType.STATION, id);
            return station != null && platform.equals(station.getBlockEntityPos()) ? station : null;
        }
    }

    public static StationBindings get(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(FACTORY, "skyrail_on_call_station_bindings");
    }

    public void describe(java.util.function.Consumer<String> output) {
        for (var link : signs.values()) {
            var saved = names.get(link.id);
            output.accept(link + " 站名=" + (saved == null ? null : saved.text.getString())
                + " 待同步=" + (saved == null ? null : saved.pending));
        }
    }

    public Link at(BlockPos pos) {
        var link = signs.get(pos);
        return link == null ? platforms.get(pos) : link;
    }

    public boolean bound(GlobalStation station) {
        var link = ids.get(station.id);
        return link != null && link.platform.equals(station.getBlockEntityPos());
    }

    @Nullable
    public Component name(ServerLevel level, Link link) {
        var saved = names.get(link.id);
        if (saved != null) return saved.text;
        var graph = graph(link);
        var station = graph == null ? null : link.station(graph);
        if (station == null) return null;
        return initializeName(level, link, station.name, null);
    }

    private Component initializeName(ServerLevel level, Link link, String nativeName, @Nullable CallSignEntity sign) {
        var legacy = CallStopNames.lookup(level, link.original == null ? link.sign : link.original);
        if (legacy == null && sign != null) legacy = sign.localName();
        var component = legacy == null ? null : legacy.component(level.registryAccess());
        if (component == null || !nativeName.equals(component.getString())) component = Component.literal(nativeName);
        saveName(level, link, new BoundName(component, null));
        return component;
    }

    private void saveName(ServerLevel level, Link link, BoundName name) {
        if (name.equals(names.put(link.id, name))) return;
        setDirty();
        NavigationStations.get(level).invalidateRows();
    }

    void rename(ServerLevel level, Link link, String text) {
        var current = name(level, link);
        if (current == null || !text.equals(current.getString())) {
            saveName(level, link, new BoundName(Component.literal(text), text));
        }
        if (hasLoadedChunk(level, link.platform)
            && level.getBlockEntity(link.platform) instanceof StationBlockEntity station) {
            syncName(level, station);
        }
    }

    @Nullable
    private Link validatedLink(StationBlockEntity block, @Nullable GlobalStation station) {
        var link = platforms.get(block.getBlockPos());
        return link != null && station != null && link.id.equals(station.id)
            && link.platform.equals(station.getBlockEntityPos()) ? link : null;
    }

    public void syncName(ServerLevel level, StationBlockEntity block) {
        if (!platforms.containsKey(block.getBlockPos())) return;
        var station = block.getStation();
        var link = validatedLink(block, station);
        if (link == null || station == null) return;
        var saved = names.get(link.id);
        if (saved == null) initializeName(level, link, station.name, null);
        else if (saved.pending != null) {
            if (saved.pending.equals(station.name)) saveName(level, link, new BoundName(saved.text, null));
            else block.updateName(saved.pending);
        }
    }

    public void stationRenamed(ServerLevel level, StationBlockEntity block) {
        if (!platforms.containsKey(block.getBlockPos())) return;
        var station = block.getStation();
        var link = validatedLink(block, station);
        if (link == null || station == null) return;
        var saved = names.get(link.id);
        if (saved == null) initializeName(level, link, station.name, null);
        else {
            var text = station.name.equals(saved.text.getString()) ? saved.text : Component.literal(station.name);
            saveName(level, link, new BoundName(text, null));
        }
    }

    private boolean insertIfAbsent(Link link) {
        if (at(link.sign) != null || at(link.platform) != null || ids.containsKey(link.id)) return false;
        signs.put(link.sign, link);
        platforms.put(link.platform, link);
        ids.put(link.id, link);
        return true;
    }

    boolean bind(ServerLevel level, CallSignEntity sign, Link link, GlobalStation station) {
        if (insertIfAbsent(link)) {
            BoundCallStops.remove(level, sign);
            NavigationStations.updateTrack(level, link.sign, link.track);
            initializeName(level, link, station.name, sign);
            setDirty();
            return true;
        }
        return false;
    }

    public void remove(ServerLevel level, BlockPos endpoint) {
        var link = at(endpoint);
        if (link == null) return;
        signs.remove(link.sign);
        platforms.remove(link.platform);
        ids.remove(link.id);
        graphIds.remove(link.id);
        names.remove(link.id);
        setDirty();
        if (link.original == null) CallStopNames.removeLocalName(level, link.sign);
        NavigationStations.updateTrack(level, link.sign, endpoint.equals(link.sign) ? null : link.original);
        if (endpoint.equals(link.platform) && hasLoadedChunk(level, link.sign)
            && level.getBlockEntity(link.sign) instanceof CallSignEntity sign) {
            BoundCallStops.add(level, sign);
        }
    }

    private static StationBindings load(CompoundTag tag, HolderLookup.Provider registries) {
        var bindings = new StationBindings();
        for (Tag value : tag.getList("Bindings", Tag.TAG_COMPOUND)) {
            var entry = (CompoundTag) value;
            if (!entry.hasUUID("Id")) continue;
            var link = new Link(BlockPos.of(entry.getLong("Sign")), BlockPos.of(entry.getLong("Station")),
                entry.getUUID("Id"), BlockPos.of(entry.getLong("Track")),
                entry.contains("Original", Tag.TAG_LONG) ? BlockPos.of(entry.getLong("Original")) : null);
            if (!bindings.insertIfAbsent(link) || !entry.contains("BoundName", Tag.TAG_STRING)) continue;
            try {
                var name = Component.Serializer.fromJson(entry.getString("BoundName"), registries);
                if (name != null) bindings.names.put(link.id, new BoundName(name,
                    entry.contains("PendingName", Tag.TAG_STRING) ? entry.getString("PendingName") : null));
            } catch (RuntimeException invalid) {
                // 无效文本在站台可用时从 Create 站名恢复。
            }
        }
        return bindings;
    }

    @Override
    public @Nonnull CompoundTag save(@Nonnull CompoundTag tag, @Nonnull HolderLookup.Provider registries) {
        var entries = new ListTag();
        for (var link : signs.values()) {
            var entry = new CompoundTag();
            entry.putLong("Sign", link.sign.asLong());
            entry.putLong("Station", link.platform.asLong());
            entry.putUUID("Id", link.id);
            entry.putLong("Track", link.track.asLong());
            if (link.original != null) entry.putLong("Original", link.original.asLong());
            var name = names.get(link.id);
            if (name != null) {
                entry.putString("BoundName", Component.Serializer.toJson(name.text, registries));
                if (name.pending != null) entry.putString("PendingName", name.pending);
            }
            entries.add(entry);
        }
        tag.put("Bindings", entries);
        return tag;
    }
}
