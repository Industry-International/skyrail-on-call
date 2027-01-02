package com.xkmxz.skyrail_on_call.server.callsign;

import com.simibubi.create.content.trains.station.GlobalStation;
import com.xkmxz.skyrail_on_call.train.template.StationNameGroup.StationName;
import com.xkmxz.skyrail_on_call.train.template.TrainTemplates;
import com.google.gson.JsonParser;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

public final class CallStopNames extends SavedData {
    private static final Factory<CallStopNames> FACTORY = new Factory<>(CallStopNames::new, CallStopNames::load, null);
    private final Map<BlockPos, StationName> names = new HashMap<>();

    @Nullable
    static StationName lookup(ServerLevel level, BlockPos key) {
        return get(level).names.get(key);
    }

    @Nullable
    public static Component platformName(ServerLevel level, GlobalStation station) {
        var bindings = StationBindings.get(level);
        var link = bindings.at(station.getBlockEntityPos());
        if (link == null || !link.id().equals(station.id)) return null;
        var name = lookup(level, bindings.nameKey(link.sign(), link.track()));
        return name == null ? null : name.component(level.registryAccess());
    }

    public static Component callSignName(ServerLevel level, BlockPos track) {
        var name = assignedName(level, track);
        return name == null ? Component.translatable("skyrail_on_call.station.call_sign")
            : name.component(level.registryAccess());
    }

    @Nullable
    public static StationName assignedName(ServerLevel level, BlockPos track) {
        return assignedName(level, track, null);
    }

    @Nullable
    static StationName assignedName(ServerLevel level, BlockPos track, @Nullable StationName preferred) {
        CallStopNames data = get(level);
        StationName saved = data.names.get(track);
        if (saved != null) {
            return saved;
        }
        StationName name = preferred == null ? randomName() : preferred;
        if (name != null) data.put(level, track, name);
        return name;
    }

    @Nullable
    static StationName randomName() {
        var pool = TrainTemplates.stationNames();
        return pool.isEmpty() ? null : pool.get(ThreadLocalRandom.current().nextInt(pool.size()));
    }

    public static void rename(ServerLevel level, BlockPos track, String name) {
        get(level).put(level, track, StationName.legacy(name));
    }

    static void removeLocalName(ServerLevel level, BlockPos sign) {
        var data = get(level);
        if (data.names.remove(sign) != null) {
            data.setDirty();
            NavigationStations.get(level).invalidateRows();
        }
    }

    private static CallStopNames get(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(FACTORY, "skyrail_on_call_station_names");
    }

    private void put(ServerLevel level, BlockPos track, StationName name) {
        NavigationStations.get(level).invalidateRows();
        names.put(track.immutable(), name);
        setDirty();
    }

    private static CallStopNames load(CompoundTag root, HolderLookup.Provider registries) {
        var data = new CallStopNames();
        for (Tag value : root.getList("Stations", Tag.TAG_COMPOUND)) {
            CompoundTag station = (CompoundTag) value;
            if (!station.contains("Track", Tag.TAG_LONG)) continue;
            BlockPos track = BlockPos.of(station.getLong("Track"));
            if (station.contains("Component", Tag.TAG_STRING)) {
                try {
                    data.names.put(track, StationName.component(JsonParser.parseString(station.getString("Component")),
                        net.minecraft.core.RegistryAccess.EMPTY));
                    continue;
                } catch (RuntimeException invalid) {
                    // Recover the plain name if the component data is invalid.
                }
            }
            if (station.contains("Translations", Tag.TAG_COMPOUND)) {
                var stored = station.getCompound("Translations");
                String legacy = stored.contains("default", Tag.TAG_STRING) ? stored.getString("default")
                    : stored.contains("en_us", Tag.TAG_STRING) ? stored.getString("en_us")
                    : stored.contains("zh_cn", Tag.TAG_STRING) ? stored.getString("zh_cn")
                    : stored.getAllKeys().stream().sorted().findFirst().map(stored::getString).orElse("");
                if (TrainTemplates.validStationName(legacy)) {
                    data.names.put(track, StationName.legacy(legacy));
                    continue;
                }
            }
            String legacy = station.getString("Name");
            if (TrainTemplates.validStationName(legacy)) {
                data.names.put(track, StationName.legacy(legacy));
            }
        }
        return data;
    }

    @Override
    @javax.annotation.Nonnull
    public CompoundTag save(@javax.annotation.Nonnull CompoundTag root, @javax.annotation.Nonnull HolderLookup.Provider registries) {
        var stations = new ListTag();
        names.forEach((track, name) -> {
            var station = new CompoundTag();
            station.putLong("Track", track.asLong());
            station.putString("Name", name.component(net.minecraft.core.RegistryAccess.EMPTY).getString());
            station.putString("Component", name.jsonValue().toString());
            stations.add(station);
        });
        root.put("Stations", stations);
        return root;
    }
}
