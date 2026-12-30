package com.xkmxz.skyrail_on_call.server.train.lifecycle;

import static com.xkmxz.skyrail_on_call.server.train.lifecycle.LoadedChunks.hasLoadedChunk;

import com.simibubi.create.Create;
import com.simibubi.create.content.trains.track.TrackBlockEntity;
import com.simibubi.create.content.trains.track.TrackPropagator;
import java.util.ArrayDeque;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** 弯轨两端分批加载时，检查已存在的轨道图是否漏掉了道岔。 */
public final class TrackConnections {
    private record Check(ServerLevel level, BlockPos pos, long due) {}
    private static final ArrayDeque<Check> pending = new ArrayDeque<>();

    public static void loaded(ChunkEvent.Load event) {
        if (!(event.getLevel() instanceof ServerLevel level) || !(event.getChunk() instanceof LevelChunk chunk)) return;
        // 等区块进入 FULL 状态再读方块实体，避免在加载事件内递归加载相邻区块。
        for (var pos : chunk.getBlockEntitiesPos()) {
            if (chunk.getBlockState(pos).getBlock() instanceof com.simibubi.create.content.trains.track.TrackBlock) {
                pending.add(new Check(level, pos.immutable(), level.getServer().getTickCount() + 20L));
            }
        }
    }

    public static void tick(ServerTickEvent.Post event) {
        for (int i = 0; i < 16 && !pending.isEmpty(); i++) {
            if (pending.getFirst().due > event.getServer().getTickCount()) break;
            var check = pending.removeFirst();
            var level = check.level;
            if (!hasLoadedChunk(level, check.pos) || !(level.getBlockEntity(check.pos) instanceof TrackBlockEntity track)) continue;
            for (var curve : List.copyOf(track.getConnections().values())) {
                var end = curve.bePositions.getSecond();
                if (!hasLoadedChunk(level, end) || !(level.getBlockEntity(end) instanceof TrackBlockEntity other)) continue;
                var reverse = other.getConnections().get(check.pos);
                if (reverse == null || !curve.secondary().equalsSansMaterial(reverse)) continue;
                var from = TrainPlacement.trackAnchor(level, check.pos);
                var to = TrainPlacement.trackAnchor(level, end);
                if (from == null || to == null || from.graph() != to.graph()) continue;
                var graph = from.graph();
                var a = graph.locateNode(level, curve.starts.getFirst());
                var b = graph.locateNode(level, curve.starts.getSecond());
                if (a == null && b == null || a != null && b != null && graph.getConnectionsFrom(a).containsKey(b)) continue;
                if (Create.RAILWAYS.trains.values().stream().anyMatch(train -> train.graph == graph)) continue;
                var junction = a == null || b != null && curve.primary ? check.pos : end;
                TrackPropagator.onRailAdded(level, junction, level.getBlockState(junction));
                Create.RAILWAYS.markTracksDirty();
            }
        }
    }

    public static void reset(ServerStoppingEvent event) {
        pending.clear();
    }
}
