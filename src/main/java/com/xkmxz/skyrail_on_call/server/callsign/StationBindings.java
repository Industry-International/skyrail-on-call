package com.xkmxz.skyrail_on_call.server.callsign;

import static com.xkmxz.skyrail_on_call.server.train.lifecycle.LoadedChunks.hasLoadedChunk;

import com.simibubi.create.Create;
import com.simibubi.create.content.trains.graph.EdgePointType;
import com.simibubi.create.content.trains.graph.TrackGraph;
import com.simibubi.create.content.trains.station.GlobalStation;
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
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

/** 每个维度独立保存。区块卸载只清理巡航索引，方块被替换才解除绑定。 */
public final class StationBindings extends SavedData {
    private static final Factory<StationBindings> FACTORY =
        new Factory<>(StationBindings::new, StationBindings::load, null);
    private final Map<BlockPos, Link> signs = new HashMap<>();
    private final Map<BlockPos, Link> platforms = new HashMap<>();
    private final Map<UUID, Link> ids = new HashMap<>();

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

    public Link at(BlockPos pos) {
        var link = signs.get(pos);
        return link == null ? platforms.get(pos) : link;
    }

    public boolean bound(GlobalStation station) {
        var link = ids.get(station.id);
        return link != null && link.platform.equals(station.getBlockEntityPos());
    }

    public BlockPos nameKey(BlockPos sign, BlockPos track) {
        var link = signs.get(sign);
        if (link == null) return track;
        return link.original == null ? sign : link.original;
    }

    private boolean insert(Link link) {
        if (at(link.sign) != null || at(link.platform) != null || ids.containsKey(link.id)) return false;
        signs.put(link.sign, link);
        platforms.put(link.platform, link);
        ids.put(link.id, link);
        return true;
    }

    boolean bind(ServerLevel level, CallSignEntity sign, Link link) {
        if (!insert(link)) return false;
        BoundCallStops.remove(level, sign);
        NavigationStations.updateTrack(level, link.sign, link.track);
        if (link.original == null) {
            var name = CallStopNames.assignedName(level, link.sign, sign.localName());
            if (name != null) sign.setLocalName(name);
        }
        setDirty();
        return true;
    }

    public void remove(ServerLevel level, BlockPos endpoint) {
        var link = at(endpoint);
        if (link == null) return;
        signs.remove(link.sign);
        platforms.remove(link.platform);
        ids.remove(link.id);
        graphIds.remove(link.id);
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
            bindings.insert(new Link(BlockPos.of(entry.getLong("Sign")), BlockPos.of(entry.getLong("Station")),
                entry.getUUID("Id"), BlockPos.of(entry.getLong("Track")),
                entry.contains("Original", Tag.TAG_LONG) ? BlockPos.of(entry.getLong("Original")) : null));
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
            entries.add(entry);
        }
        tag.put("Bindings", entries);
        return tag;
    }
}
