package com.xkmxz.skyrail_on_call.server.callsign;

import static com.xkmxz.skyrail_on_call.server.train.lifecycle.LoadedChunks.hasLoadedChunk;

import com.xkmxz.skyrail_on_call.block.entity.CallSignEntity;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import javax.annotation.Nonnull;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.saveddata.SavedData;

public final class NavigationStations extends SavedData {
    private static final Factory<NavigationStations> FACTORY =
        new Factory<>(NavigationStations::new, NavigationStations::load, null);
    private final Map<GlobalPos, Station> stations = new HashMap<>();
    private final Map<GlobalPos, Long> deleteCooldowns = new HashMap<>();

    private long revision;

    public long revision() {
        return revision;
    }

    void invalidateRows() {
        revision++;
    }

    private void stationsChanged() {
        invalidateRows();
        setDirty();
    }

    public long deleteReadyAt(GlobalPos sign) {
        return deleteCooldowns.getOrDefault(sign, 0L);
    }

    public void rememberDeletion(GlobalPos sign, long now, long readyAt) {
        deleteCooldowns.values().removeIf(expiry -> expiry <= now);
        deleteCooldowns.put(sign, readyAt);
        setDirty();
    }
    private final Map<UUID, Set<GlobalPos>> discoveries = new HashMap<>();

    public record Station(GlobalPos sign, BlockPos track, UUID owner) {
        public GlobalPos target() {
            return GlobalPos.of(sign.dimension(), track);
        }

        public Component name(ServerPlayer player) {
            var level = player.server.getLevel(sign.dimension());
            if (level != null) {
                var bindings = StationBindings.get(level);
                var link = bindings.at(sign.pos());
                if (link != null) {
                    var name = bindings.name(level, link);
                    if (name != null) return name;
                } else {
                    var assigned = CallStopNames.assignedName(level, track);
                    if (assigned != null) return assigned.component(player.registryAccess());
                }
            }
            return Component.translatable("skyrail_on_call.nav.fallback", track.toShortString());
        }
    }

    public static NavigationStations get(ServerPlayer player) {
        return get(player.serverLevel());
    }

    public static NavigationStations get(ServerLevel level) {
        //noinspection resource
        return level.getServer().overworld().getDataStorage().computeIfAbsent(FACTORY, "skyrail_on_call_navigation");
    }

    static void updateTrack(ServerLevel level, BlockPos pos, BlockPos track) {
        var data = get(level);
        var key = GlobalPos.of(level.dimension(), pos);
        var old = data.stations.get(key);
        if (old == null) return;
        if (track == null) data.stations.remove(key);
        else data.stations.put(key, new Station(key, track, old.owner()));
        data.stationsChanged();
    }

    public boolean canManage(ServerPlayer player, CallSignEntity sign) {
        //noinspection resource
        var station = stations.get(GlobalPos.of(player.serverLevel().dimension(), sign.getBlockPos()));
        var owner = station == null ? sign.nameOwner() : station.owner();
        return owner == null || player.hasPermissions(2) || player.getUUID().equals(owner);
    }

    public Station discover(ServerPlayer player, CallSignEntity sign) {
        if (sign.track() == null) return null;
        //noinspection resource
        var key = GlobalPos.of(player.serverLevel().dimension(), sign.getBlockPos());
        var old = stations.get(key);
        var nameOwner = sign.nameOwner();
        var station = new Station(key, sign.track(), old == null
            ? nameOwner == null ? player.getUUID() : nameOwner
            : old.owner());
        if (!station.equals(stations.put(key, station))) stationsChanged();
        if (discoveries.computeIfAbsent(player.getUUID(), id -> new HashSet<>()).add(key)) setDirty();
        station.name(player);
        return station;
    }

    public Station get(ServerPlayer player, GlobalPos key) {
        if (key == null || !discoveries.getOrDefault(player.getUUID(), Set.of()).contains(key)) return null;
        var station = stations.get(key);
        if (station == null) return null;
        var level = player.server.getLevel(key.dimension());
        if (level != null && hasLoadedChunk(level, key.pos())) {
            if (!(level.getBlockEntity(key.pos()) instanceof CallSignEntity sign) || sign.track() == null) return null;
            if (!station.track().equals(sign.track())) {
                station = new Station(key, sign.track(), station.owner());
                stations.put(key, station);
                stationsChanged();
            }
        }
        return station;
    }

    public Set<GlobalPos> discovered(ServerPlayer player) {
        return discoveries.getOrDefault(player.getUUID(), Set.of());
    }

    public static CompoundTag position(GlobalPos pos) {
        var tag = new CompoundTag();
        tag.putString("Dimension", pos.dimension().location().toString());
        tag.putLong("Pos", pos.pos().asLong());
        return tag;
    }

    public static GlobalPos position(CompoundTag tag) {
        var dimension = ResourceLocation.tryParse(tag.getString("Dimension"));
        return dimension == null || !tag.contains("Pos", Tag.TAG_LONG) ? null
            : GlobalPos.of(ResourceKey.create(Registries.DIMENSION, dimension), BlockPos.of(tag.getLong("Pos")));
    }

    private static NavigationStations load(CompoundTag root, HolderLookup.Provider registries) {
        var data = new NavigationStations();
        for (Tag entry : root.getList("DeleteCooldowns", Tag.TAG_COMPOUND)) {
            var tag = (CompoundTag) entry;
            var pos = position(tag);
            if (pos != null) data.deleteCooldowns.put(pos, tag.getLong("ReadyAt"));
        }
        for (Tag entry : root.getList("Stations", Tag.TAG_COMPOUND)) {
            var tag = (CompoundTag) entry;
            var pos = position(tag);
            if (pos != null && tag.hasUUID("Owner")) {
                data.stations.put(pos, new Station(pos, BlockPos.of(tag.getLong("Track")), tag.getUUID("Owner")));
            }
        }
        for (Tag entry : root.getList("Players", Tag.TAG_COMPOUND)) {
            var tag = (CompoundTag) entry;
            if (!tag.hasUUID("Player")) continue;
            var known = data.discoveries.computeIfAbsent(tag.getUUID("Player"), id -> new HashSet<>());
            for (Tag value : tag.getList("Known", Tag.TAG_COMPOUND)) {
                var pos = position((CompoundTag) value);
                if (pos != null) known.add(pos);
            }
        }
        return data;
    }

    @Override
    @Nonnull
    public CompoundTag save(@Nonnull CompoundTag root, @Nonnull HolderLookup.Provider registries) {
        var saved = new ListTag();
        stations.forEach((pos, station) -> {
            var tag = position(pos);
            tag.putLong("Track", station.track().asLong());
            tag.putUUID("Owner", station.owner());
            saved.add(tag);
        });
        root.put("Stations", saved);
        var cooldowns = new ListTag();
        deleteCooldowns.forEach((pos, expiry) -> {
            var tag = position(pos);
            tag.putLong("ReadyAt", expiry);
            cooldowns.add(tag);
        });
        root.put("DeleteCooldowns", cooldowns);
        var players = new ListTag();
        discoveries.forEach((id, known) -> {
            var tag = new CompoundTag();
            tag.putUUID("Player", id);
            var list = new ListTag();
            known.forEach(pos -> list.add(position(pos)));
            tag.put("Known", list);
            players.add(tag);
        });
        root.put("Players", players);
        return root;
    }
}
