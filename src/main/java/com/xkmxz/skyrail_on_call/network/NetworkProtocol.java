package com.xkmxz.skyrail_on_call.network;

import com.xkmxz.skyrail_on_call.Skyrail_on_call;
import com.xkmxz.skyrail_on_call.server.menu.TrainEditorPayload;
import com.xkmxz.skyrail_on_call.server.train.network.MonitorPayload;
import com.xkmxz.skyrail_on_call.server.train.runtime.NetworkTraffic.Channel;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.common.extensions.ICommonPacketListener;

/** 方向由统计通道决定。协议 ID 显式声明，枚举重排不影响存档或连接。 */
public enum NetworkProtocol {
    BINDING_SELECTION("binding_selection", "1", false, Channel.BINDING),
    CLAIM_SEARCH("claim_search", "1", false, Channel.CLAIM_SEARCH),
    NAV_REQUEST("nav_request", "1", false, Channel.NAV_REQUEST),
    NAV_STATE("nav_state", "1", false, Channel.NAV_STATE),
    NAV_RESYNC("nav_resync", "1", true, Channel.NAV_REQUEST),
    NAV_PATCH("nav_patch", "1", true, Channel.NAV_DELTA),
    NAV_ROUTE_PATCH("nav_route_patch", "1", true, Channel.NAV_DELTA),
    NAV_DELTA("nav_delta", "1", true, Channel.NAV_DELTA),
    CRUISE_INPUT("cruise_input", "1", false, Channel.CRUISE),
    STATION_INPUT("station_input", "1", false, Channel.STATION),
    PHYSICS_DRIVE("physics_drive", "1", false, Channel.PHYSICS_INPUT),
    PHYSICS_DRIVE_STATE("physics_drive_state", "1", false, Channel.PHYSICS_STATE),
    GENERATION_STATE("generation_state", "1", false, Channel.GENERATION_STATE),
    GENERATION_REQUEST("generation_request", "1", false, Channel.GENERATION_REQUEST),
    GENERATION_CONDITIONAL("generation_conditional", "1", true, Channel.GENERATION_REQUEST),
    GENERATION_WEIGHTS("generation_weights", "1", true, Channel.GENERATION_STATE),
    GENERATION_PATCH("generation_patch", "1", true, Channel.GENERATION_REQUEST),
    GENERATION_SAVED("generation_saved", "1", true, Channel.GENERATION_STATE),
    MONITOR_STATE("monitor_state", "1", false, Channel.HISTORY_STATE),
    MONITOR_REQUEST("monitor_request", "1", false, Channel.HISTORY_REQUEST),
    MONITOR_RESUME("monitor_resume", "1", true, Channel.HISTORY_INITIAL),
    MONITOR_COMBINED("monitor_combined", "1", true, Channel.HISTORY_STATE),
    MONITOR_RESUMED("monitor_resumed", "1", true, Channel.HISTORY_STATE),
    DIAGNOSTICS_REQUEST("diagnostics_request", "1", true, Channel.TRAFFIC_REQUEST),
    DIAGNOSTICS_STATE("diagnostics_state", "1", true, Channel.TRAFFIC_STATE),
    TRAFFIC_STATE("traffic_state", "1", true, Channel.TRAFFIC_STATE),
    TRAFFIC_BROADCAST_STATE("traffic_broadcast_state", "1", true, Channel.TRAFFIC_STATE),
    TRAFFIC_UPDATE("traffic_update", "1", true, Channel.TRAFFIC_STATE),
    TRAFFIC_POLL("traffic_poll", "1", true, Channel.TRAFFIC_REQUEST),
    TRAFFIC_REQUEST("traffic_request", "1", true, Channel.TRAFFIC_REQUEST),
    TRAIN_SETTINGS("train_settings", "2", false, Channel.SETTINGS),
    TRAIN_CAPTURE("train_capture", "1", false, Channel.CAPTURE),
    TRAIN_EDITOR_ACTION("train_editor_action", "1", false, Channel.EDIT_ACTION),
    TRAIN_EDITOR_ACK("train_editor_ack", "1", true, Channel.EDIT_REPLY),
    TRAIN_EDITOR_STATE("train_editor_state", "1", false, Channel.EDIT_STATE),
    TRAIN_CAPTURE_CORNER("train_capture_corner", "1", false, Channel.CAPTURE_CORNER),
    TRAIN_EXPANSION_CORNER("train_expansion_corner", "1", false, Channel.EXPANSION_CORNER);

    private static final Map<ResourceLocation, NetworkProtocol> BY_ID = new HashMap<>();

    static {
        for (var protocol : values()) {
            if (BY_ID.put(protocol.id, protocol) != null)
                throw new IllegalStateException("Duplicate protocol " + protocol.id);
        }
    }

    private final ResourceLocation id;
    final String version;
    final boolean optional;
    final Channel channel;

    NetworkProtocol(String path, String version, boolean optional, Channel channel) {
        id = ResourceLocation.fromNamespaceAndPath(Skyrail_on_call.ID, path);
        this.version = version;
        this.optional = optional;
        this.channel = channel;
    }

    boolean available(ICommonPacketListener listener) {
        return listener.hasChannel(id);
    }

    public <T extends CustomPacketPayload> CustomPacketPayload.Type<T> type() {
        return new CustomPacketPayload.Type<>(id);
    }

    static NetworkProtocol lookup(CustomPacketPayload.Type<?> type) {
        var protocol = BY_ID.get(type.id());
        if (protocol == null) throw new IllegalArgumentException("Unknown protocol " + type.id());
        return protocol;
    }

    Channel classify(CustomPacketPayload packet) {
        return switch (packet) {
            case MonitorPayload.Request request when request.after() == 0 -> Channel.HISTORY_INITIAL;
            case MonitorPayload.State state when state.samples().isEmpty() -> Channel.HISTORY_EMPTY;
            case MonitorPayload.Resumed resumed when resumed.state().samples().isEmpty() -> Channel.HISTORY_EMPTY;
            case MonitorPayload.Combined combined when combined.state().samples().isEmpty() -> Channel.HISTORY_EMPTY;
            case TrainEditorPayload.State state when state.reply() -> Channel.EDIT_REPLY;
            default -> channel;
        };
    }

    public static void checkDirection(CustomPacketPayload packet, boolean upload) {
        var protocol = lookup(packet.type());
        if (protocol.channel.upload != upload)
            throw new IllegalArgumentException("Wrong send direction for " + protocol.id);
    }
}
