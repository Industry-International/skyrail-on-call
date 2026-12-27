package com.xkmxz.skyrail_on_call.server.callsign;

import com.xkmxz.skyrail_on_call.train.template.TrainTemplates;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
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
    private final Map<BlockPos, String> names = new HashMap<>();

    public static Component displayName(ServerLevel level, BlockPos track) {
        CallStopNames data = get(level);
        String saved = data.names.get(track);
        if (saved != null) {
            return Component.literal(saved);
        }
        var pool = TrainTemplates.stationNames();
        if (pool.isEmpty()) {
            return Component.translatable("skyrail_on_call.station.call_sign");
        }
        String name = pool.get(ThreadLocalRandom.current().nextInt(pool.size()));
        data.put(track, name);
        return Component.literal(name);
    }

    public static void rename(ServerLevel level, BlockPos track, String name) {
        get(level).put(track, name);
    }

    private static CallStopNames get(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(FACTORY, "skyrail_on_call_station_names");
    }

    private void put(BlockPos track, String name) {
        names.put(track.immutable(), name);
        setDirty();
    }

    private static CallStopNames load(CompoundTag root, HolderLookup.Provider registries) {
        var data = new CallStopNames();
        for (Tag value : root.getList("Stations", Tag.TAG_COMPOUND)) {
            CompoundTag station = (CompoundTag) value;
            String name = station.getString("Name");
            if (station.contains("Track", Tag.TAG_LONG) && TrainTemplates.validStationName(name)) {
                data.names.put(BlockPos.of(station.getLong("Track")), name);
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
            station.putString("Name", name);
            stations.add(station);
        });
        root.put("Stations", stations);
        return root;
    }
}
