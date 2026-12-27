package com.xkmxz.skyrail_on_call.server.callsign;

import com.xkmxz.skyrail_on_call.train.template.StationNameGroup.StationName;
import com.xkmxz.skyrail_on_call.train.template.TrainTemplates;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ThreadLocalRandom;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

public final class CallStopNames extends SavedData {
    private static final Factory<CallStopNames> FACTORY = new Factory<>(CallStopNames::new, CallStopNames::load, null);
    private final Map<BlockPos, StationName> names = new HashMap<>();

    @Nullable
    public static StationName assignedName(ServerLevel level, BlockPos track) {
        CallStopNames data = get(level);
        StationName saved = data.names.get(track);
        if (saved != null) {
            return saved;
        }
        var pool = TrainTemplates.stationNames();
        if (pool.isEmpty()) {
            return null;
        }
        StationName name = pool.get(ThreadLocalRandom.current().nextInt(pool.size()));
        data.put(track, name);
        return name;
    }

    public static void rename(ServerLevel level, BlockPos track, String name) {
        get(level).put(track, StationName.legacy(name));
    }

    private static CallStopNames get(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(FACTORY, "skyrail_on_call_station_names");
    }

    private void put(BlockPos track, StationName name) {
        names.put(track.immutable(), name);
        setDirty();
    }

    private static CallStopNames load(CompoundTag root, HolderLookup.Provider registries) {
        var data = new CallStopNames();
        for (Tag value : root.getList("Stations", Tag.TAG_COMPOUND)) {
            CompoundTag station = (CompoundTag) value;
            if (!station.contains("Track", Tag.TAG_LONG)) continue;
            BlockPos track = BlockPos.of(station.getLong("Track"));
            if (station.contains("Translations", Tag.TAG_COMPOUND)) {
                var stored = station.getCompound("Translations");
                var translations = new TreeMap<String, String>();
                stored.getAllKeys().forEach(locale -> translations.put(locale, stored.getString(locale)));
                try {
                    data.names.put(track, new StationName(translations));
                    continue;
                } catch (IllegalArgumentException invalid) {
                    // Recover the plain name if the translation data is invalid.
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
    public CompoundTag save(CompoundTag root, HolderLookup.Provider registries) {
        var stations = new ListTag();
        names.forEach((track, name) -> {
            var station = new CompoundTag();
            station.putLong("Track", track.asLong());
            station.putString("Name", name.display("en_us"));
            var translations = new CompoundTag();
            name.translations().forEach(translations::putString);
            station.put("Translations", translations);
            stations.add(station);
        });
        root.put("Stations", stations);
        return root;
    }
}
