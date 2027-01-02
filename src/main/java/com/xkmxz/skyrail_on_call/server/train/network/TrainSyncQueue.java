package com.xkmxz.skyrail_on_call.server.train.network;

import com.simibubi.create.Create;
import com.simibubi.create.content.trains.entity.AddTrainPacket;
import com.simibubi.create.content.trains.entity.RemoveTrainPacket;
import com.simibubi.create.content.trains.entity.Train;
import com.xkmxz.skyrail_on_call.server.menu.ClaimMenu;
import com.xkmxz.skyrail_on_call.server.menu.NavigationMenu;
import com.xkmxz.skyrail_on_call.server.train.runtime.ComponentLifecycle;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainChange;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.MinecraftServer;

public final class TrainSyncQueue {
    public record Broadcast(Train train, String event, CustomPacketPayload packet) {}

    private final MinecraftServer server;
    private final Consumer<Broadcast> send;
    private final Map<Train, UUID> owners = new IdentityHashMap<>();
    private final Set<UUID> selected = new HashSet<>();
    private boolean listChanged;

    public TrainSyncQueue(MinecraftServer server, ComponentLifecycle events, Consumer<Broadcast> send) {
        this.server = server;
        this.send = send;
        events.onDetach(train -> {
            owners.remove(train);
            listChanged = true;
        });
        events.onFinishTick(this::flush);
        events.onShutdown(this::clear);
    }

    public void changed(Train train, TrainChange change, UUID previousOwner) {
        var policy = TrainSyncPolicy.forChange(change);
        switch (policy) {
            case LOCAL -> { return; }
            case SELECTED -> {
                selected.add(train.id);
                return;
            }
            case LIST -> {
                // 同一实例可能暂时注销后重新注册，刻末按最终注册实例复核所有者。
                listChanged = true;
                return;
            }
            case OWNER -> {
                if (Objects.equals(previousOwner, train.owner)) return;
                // null 也是有效的原始所有者，不能用 putIfAbsent 覆盖。
                if (!owners.containsKey(train)) owners.put(train, previousOwner);
            }
            case ADD -> {
                if (Create.RAILWAYS.trains.get(train.id) != train) return;
                owners.remove(train);
                send.accept(new Broadcast(train, change == TrainChange.SPAWN ? "spawn" : "edit", new AddTrainPacket(train)));
            }
            case REMOVE -> {
                owners.remove(train);
                if (!Create.RAILWAYS.trains.containsKey(train.id))
                    send.accept(new Broadcast(train, "remove", new RemoveTrainPacket(train)));
            }
        }
        listChanged = true;
    }

    private void flush() {
        if (!listChanged && selected.isEmpty()) return;
        try {
            owners.forEach((train, previous) -> {
                if (Create.RAILWAYS.trains.get(train.id) == train && !Objects.equals(previous, train.owner))
                    send.accept(new Broadcast(train, "owner", new AddTrainPacket(train)));
            });
            for (var player : server.getPlayerList().getPlayers()) {
                if (player.containerMenu instanceof NavigationMenu menu)
                    menu.invalidateTrains(listChanged, selected);
                else if (player.containerMenu instanceof ClaimMenu claims)
                    claims.invalidateTrains(listChanged, selected);
            }
        } finally {
            clear();
        }
    }

    private void clear() {
        owners.clear();
        selected.clear();
        listChanged = false;
    }
}
