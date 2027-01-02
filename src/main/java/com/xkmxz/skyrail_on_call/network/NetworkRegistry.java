package com.xkmxz.skyrail_on_call.network;

import com.xkmxz.skyrail_on_call.server.callsign.BindingSelection;
import com.xkmxz.skyrail_on_call.server.config.ConfigPayload;
import com.xkmxz.skyrail_on_call.server.menu.ClaimSearchPayload;
import com.xkmxz.skyrail_on_call.server.menu.NavigationPayload;
import com.xkmxz.skyrail_on_call.server.menu.TrainCapturePayload;
import com.xkmxz.skyrail_on_call.server.menu.TrainEditorPayload;
import com.xkmxz.skyrail_on_call.server.menu.TrainSettingsPayload;
import com.xkmxz.skyrail_on_call.server.train.capture.TrainCaptureCornerPayload;
import com.xkmxz.skyrail_on_call.server.train.lifecycle.TrainExpansionCornerPayload;
import com.xkmxz.skyrail_on_call.server.train.network.CruiseInputPayload;
import com.xkmxz.skyrail_on_call.server.train.network.DiagnosticsPayload;
import com.xkmxz.skyrail_on_call.server.train.network.GenerationPayload;
import com.xkmxz.skyrail_on_call.server.train.network.MonitorPayload;
import com.xkmxz.skyrail_on_call.server.train.network.CachePayload;
import com.xkmxz.skyrail_on_call.server.train.network.MemoryPayload;
import com.xkmxz.skyrail_on_call.server.train.network.PhysicsDrivePayload;
import com.xkmxz.skyrail_on_call.server.train.network.StationInputPayload;
import com.xkmxz.skyrail_on_call.server.train.network.PreviewPayload;
import com.xkmxz.skyrail_on_call.server.train.network.TrafficPayload;
import java.util.EnumSet;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadHandler;

public final class NetworkRegistry {
    private final RegisterPayloadHandlersEvent event;
    private final EnumSet<NetworkProtocol> remaining = EnumSet.allOf(NetworkProtocol.class);

    private NetworkRegistry(RegisterPayloadHandlersEvent event) {
        this.event = event;
    }

    public static void register(RegisterPayloadHandlersEvent event) {
        var registry = new NetworkRegistry(event);
        BindingSelection.register(registry);
        ClaimSearchPayload.register(registry);
        NavigationPayload.register(registry);
        CruiseInputPayload.register(registry);
        StationInputPayload.register(registry);
        PhysicsDrivePayload.register(registry);
        GenerationPayload.register(registry);
        ConfigPayload.register(registry);
        MonitorPayload.register(registry);
        CachePayload.register(registry);
        MemoryPayload.register(registry);
        PreviewPayload.register(registry);
        TrafficPayload.register(registry);
        DiagnosticsPayload.register(registry);
        TrainSettingsPayload.register(registry);
        TrainCapturePayload.register(registry);
        TrainEditorPayload.register(registry);
        TrainCaptureCornerPayload.register(registry);
        TrainExpansionCornerPayload.register(registry);
        if (!registry.remaining.isEmpty())
            throw new IllegalStateException("Missing payload handlers: " + registry.remaining);
    }

    public <T extends CustomPacketPayload> void bind(CustomPacketPayload.Type<T> type,
                                                    StreamCodec<? super RegistryFriendlyByteBuf, T> codec,
                                                    IPayloadHandler<T> handler) {
        var protocol = NetworkProtocol.lookup(type);
        if (!remaining.remove(protocol)) throw new IllegalStateException("Duplicate handler for " + type.id());
        var registrar = event.registrar("3");
        if (protocol == NetworkProtocol.MEMORY_REQUEST || protocol == NetworkProtocol.MEMORY_STATE
            || protocol == NetworkProtocol.CONFIG_REQUEST || protocol == NetworkProtocol.CONFIG_STATE
            || protocol == NetworkProtocol.CACHE_REQUEST || protocol == NetworkProtocol.CACHE_STATE)
            registrar = registrar.optional();
        StreamCodec<RegistryFriendlyByteBuf, T> playCodec = codec.cast();
        var measured = protocol.channel.measure(playCodec, protocol::classify);
        IPayloadHandler<T> activeHandler = (packet, context) -> {
            var connection = context.connection();
            if (connection.isConnected() && connection.getPacketListener() == context.listener())
                handler.handle(packet, context);
        };
        if (protocol.channel.upload) registrar.playToServer(type, measured, activeHandler);
        else registrar.playToClient(type, measured, activeHandler);
    }
}
