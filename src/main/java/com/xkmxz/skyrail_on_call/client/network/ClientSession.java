package com.xkmxz.skyrail_on_call.client.network;

import com.xkmxz.skyrail_on_call.Skyrail_on_call;
import com.xkmxz.skyrail_on_call.client.TrainCollectorOutline;
import com.xkmxz.skyrail_on_call.client.input.CruiseControls;
import com.xkmxz.skyrail_on_call.client.screen.ClientCaches;
import com.xkmxz.skyrail_on_call.network.NetworkSession;
import com.xkmxz.skyrail_on_call.server.config.ConfigPayload;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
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
    private long configToken;
    private String configModule;
    private CompletableFuture<ConfigPayload.State> configReply;

    private ClientSession(ClientPacketListener connection) {
        super(connection);
        this.connection = connection;
    }

    private void release() {
        if (configReply != null) configReply.cancel(false);
        configReply = null;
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

    public CompletableFuture<ConfigPayload.State> readConfig(String module) {
        return requestConfig(module, ConfigPayload.EMPTY, Map.of());
    }

    public CompletableFuture<ConfigPayload.State> saveConfig(String module, UUID revision, Map<String, String> changes) {
        if (changes.isEmpty() || revision.equals(ConfigPayload.EMPTY))
            throw new IllegalArgumentException("Expected a versioned configuration patch");
        return requestConfig(module, revision, changes);
    }

    private CompletableFuture<ConfigPayload.State> requestConfig(String module, UUID revision, Map<String, String> changes) {
        if (!active() || !connection.hasChannel(ConfigPayload.Request.TYPE) || !connection.hasChannel(ConfigPayload.State.TYPE))
            return CompletableFuture.failedFuture(new IllegalStateException("Remote configuration unavailable"));
        if (configReply != null && !configReply.isDone())
            return CompletableFuture.failedFuture(new IllegalStateException("Configuration request in progress"));
        var request = new ConfigPayload.Request(nextToken(), module, revision, changes);
        configModule = module;
        configToken = request.token();
        var reply = new CompletableFuture<ConfigPayload.State>();
        configReply = reply;
        try {
            ClientNetwork.send(request);
        } catch (RuntimeException error) {
            reply.completeExceptionally(error);
        }
        return reply.orTimeout(10, TimeUnit.SECONDS);
    }

    public static void receiveConfig(ConfigPayload.State response) {
        var session = current;
        if (session != null && session.active() && session.configReply != null
            && session.configToken == response.token() && session.configModule.equals(response.module())) {
            session.configReply.complete(response);
        }
    }

    @Nullable
    public State catalog() {
        return catalog;
    }

    public void setCatalog(@Nullable State confirmed) {
        catalog = confirmed;
    }
}
