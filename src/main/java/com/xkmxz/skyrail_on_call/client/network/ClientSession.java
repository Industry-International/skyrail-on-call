package com.xkmxz.skyrail_on_call.client.network;

import com.xkmxz.skyrail_on_call.Skyrail_on_call;
import com.xkmxz.skyrail_on_call.client.TrainCollectorOutline;
import com.xkmxz.skyrail_on_call.client.input.CruiseControls;
import com.xkmxz.skyrail_on_call.client.screen.ClientCaches;
import com.xkmxz.skyrail_on_call.network.NetworkSession;
import com.xkmxz.skyrail_on_call.server.train.network.GenerationPayload.State;
import javax.annotation.Nullable;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.minecraft.client.multiplayer.ClientLevel;

@EventBusSubscriber(modid = Skyrail_on_call.ID, value = Dist.CLIENT)
public final class ClientSession extends NetworkSession {
    private static ClientSession current;
    private final ClientPacketListener connection;
    public final ClientDebug debug = new ClientDebug();
    public final com.xkmxz.skyrail_on_call.client.screen.NavigationTracks tracks =
        new com.xkmxz.skyrail_on_call.client.screen.NavigationTracks();
    private long sequence;
    private State catalog;

    private ClientSession(ClientPacketListener connection) {
        super(connection);
        this.connection = connection;
    }

    private void release() {
        catalog = null;
        tracks.clear();
        CruiseControls.unload(null);
        TrainCollectorOutline.unload(null);
        ClientCaches.disconnect();
    }

    @Nullable
    public static ClientSession current() {
        var listener = Minecraft.getInstance().getConnection();
        if (listener == null || !listener.getConnection().isConnected()) return null;
        if (current == null || current.connection != listener) {
            if (current != null) current.release();
            current = new ClientSession(listener);
        }
        return current;
    }

    @SubscribeEvent
    public static void unload(LevelEvent.Unload event) {
        if (!(event.getLevel() instanceof ClientLevel level)) return;
        Minecraft.getInstance().execute(() -> {
            CruiseControls.unload(level);
            TrainCollectorOutline.unload(level);
            ClientCaches.current().unload(level);
            if (current != null) current.tracks.unload(level);
        });
    }

    @SubscribeEvent
    public static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        if (current == null) return;
        if (event.getConnection() != null && event.getConnection() != current.connection.getConnection()) return;
        current.release();
        current = null;
    }

    public boolean active() {
        return current == this && Minecraft.getInstance().getConnection() == connection
            && connection.getConnection().isConnected();
    }

    public long nextToken() {
        return ++sequence;
    }

    @Nullable
    public State catalog() {
        return catalog;
    }

    public void setCatalog(@Nullable State confirmed) {
        catalog = confirmed;
    }
}
