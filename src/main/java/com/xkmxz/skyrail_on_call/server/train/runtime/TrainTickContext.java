package com.xkmxz.skyrail_on_call.server.train.runtime;

import com.simibubi.create.content.trains.entity.Train;
import com.xkmxz.skyrail_on_call.server.train.lifecycle.TemporaryTrains;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;

/** 仅在服务端 Post 阶段有效。首次需要乘车信息时才遍历在线玩家。 */
public final class TrainTickContext {
    private final Map<Train, ServerPlayer> riders = new IdentityHashMap<>();
    private final List<ServerPlayer> passengers = new ArrayList<>();
    private final List<ServerPlayer> passengerView = Collections.unmodifiableList(passengers);
    private boolean sampled;
    private MinecraftServer server;
    private int tick;
    private long gameTime;

    void update(MinecraftServer server) {
        this.server = server;
        tick = server.getTickCount();
        gameTime = server.overworld().getGameTime();
    }

    void clear() {
        riders.clear();
        passengers.clear();
        sampled = false;
        server = null;
        tick = 0;
        gameTime = 0;
    }

    private void checkActive() {
        if (server == null) throw new IllegalStateException("TrainTickContext outside server Post");
    }

    public MinecraftServer server() {
        checkActive();
        return server;
    }

    public PlayerList playerList() {
        checkActive();
        return server.getPlayerList();
    }

    public int tick() {
        checkActive();
        return tick;
    }

    public long gameTime() {
        checkActive();
        return gameTime;
    }

    void invalidateRiders() {
        sampled = false;
    }

    public List<ServerPlayer> passengerCandidates() {
        checkActive();
        // 只发送提示时直接遍历在线列表，避免特意建立乘车索引。
        return sampled ? passengerView : server.getPlayerList().getPlayers();
    }

    private void sampleRiders() {
        riders.clear();
        passengers.clear();
        for (var player : server.getPlayerList().getPlayers()) {
            var train = TemporaryTrains.playerTrain(player);
            if (train == null) continue;
            riders.put(train, player);
            passengers.add(player);
        }
        sampled = true;
    }

    public boolean hasRider(Train train) {
        checkActive();
        if (!sampled) sampleRiders();
        var rider = riders.get(train);
        if (rider == null) return false;
        if (TemporaryTrains.playerTrain(rider) == train) return true;
        // 抽样后乘客可能已经下车，再检查是否仍有其他玩家乘坐。
        for (var player : server.getPlayerList().getPlayers()) {
            if (TemporaryTrains.playerTrain(player) == train) return true;
        }
        return false;
    }
}
