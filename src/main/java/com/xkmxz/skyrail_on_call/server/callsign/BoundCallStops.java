package com.xkmxz.skyrail_on_call.server.callsign;

import com.xkmxz.skyrail_on_call.block.entity.CallSignEntity;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

public final class BoundCallStops {
    private static final Map<ServerLevel, Map<BlockPos, Set<BlockPos>>> LEVELS = new WeakHashMap<>();

    public static void add(ServerLevel level, CallSignEntity sign) {
        if (sign.originalTrack() != null && StationBindings.get(level).at(sign.getBlockPos()) == null) {
            LEVELS.computeIfAbsent(level, key -> new HashMap<>())
                .computeIfAbsent(sign.originalTrack(), key -> new HashSet<>()).add(sign.getBlockPos());
        }
    }

    public static void remove(ServerLevel level, CallSignEntity sign) {
        var tracks = LEVELS.get(level);
        if (tracks == null || sign.originalTrack() == null) {
            return;
        }
        var signs = tracks.get(sign.originalTrack());
        if (signs != null && signs.remove(sign.getBlockPos()) && signs.isEmpty()) {
            tracks.remove(sign.originalTrack());
        }
    }

    public static boolean contains(ServerLevel level, BlockPos track) {
        var tracks = LEVELS.get(level);
        return tracks != null && tracks.containsKey(track);
    }

    public static void forEachTrack(ServerLevel level, Consumer<BlockPos> action) {
        var tracks = LEVELS.get(level);
        if (tracks != null) tracks.keySet().forEach(action);
    }

    private BoundCallStops() {}
}
