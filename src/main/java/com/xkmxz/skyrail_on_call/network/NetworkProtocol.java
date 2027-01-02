package com.xkmxz.skyrail_on_call.network;

import com.xkmxz.skyrail_on_call.Skyrail_on_call;
import com.xkmxz.skyrail_on_call.server.menu.TrainEditorPayload;
import com.xkmxz.skyrail_on_call.server.train.network.MonitorPayload;
import com.xkmxz.skyrail_on_call.server.train.runtime.NetworkTraffic.Channel;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** 方向由统计通道决定。协议 ID 显式声明，枚举重排不影响存档或连接。 */
public enum NetworkProtocol {
    BINDING_SELECTION("binding_selection", Channel.BINDING),
    CLAIM_SEARCH("claim_search", Channel.CLAIM_SEARCH),
    NAV_REQUEST("nav_request", Channel.NAV_REQUEST),
    NAV_STATE("nav_state", Channel.NAV_STATE),
    NAV_RESYNC("nav_resync", Channel.NAV_REQUEST),
    NAV_ROUTE_PATCH("nav_route_patch", Channel.NAV_DELTA),
    CRUISE_INPUT("cruise_input", Channel.CRUISE),
    STATION_INPUT("station_input", Channel.STATION),
    PHYSICS_DRIVE("physics_drive", Channel.PHYSICS_INPUT),
    PHYSICS_DRIVE_STATE("physics_drive_state", Channel.PHYSICS_STATE),
    GENERATION_STATE("generation_state", Channel.GENERATION_STATE),
    GENERATION_REQUEST("generation_request", Channel.GENERATION_REQUEST),
    GENERATION_CONDITIONAL("generation_conditional", Channel.GENERATION_REQUEST),
    GENERATION_WEIGHTS("generation_weights", Channel.GENERATION_STATE),
    GENERATION_SAVED("generation_saved", Channel.GENERATION_STATE),
    CONFIG_REQUEST("config_request", Channel.GENERATION_REQUEST),
    CONFIG_STATE("config_state", Channel.GENERATION_STATE),
    PREVIEW_REQUEST("preview_request", Channel.HISTORY_REQUEST),
    PREVIEW_STATE("preview_state", Channel.HISTORY_STATE),
    MONITOR_STATE("monitor_state", Channel.HISTORY_STATE),
    MONITOR_REQUEST("monitor_request", Channel.HISTORY_REQUEST),
    MONITOR_RESUME("monitor_resume", Channel.HISTORY_INITIAL),
    MONITOR_COMBINED("monitor_combined", Channel.HISTORY_STATE),
    CACHE_REQUEST("cache_request", Channel.HISTORY_REQUEST),
    CACHE_STATE("cache_state", Channel.HISTORY_STATE),
    MEMORY_REQUEST("memory_request", Channel.HISTORY_REQUEST),
    MEMORY_STATE("memory_state", Channel.HISTORY_STATE),
    DIAGNOSTICS_REQUEST("diagnostics_request", Channel.TRAFFIC_REQUEST),
    DIAGNOSTICS_STATE("diagnostics_state", Channel.TRAFFIC_STATE),
    TRAFFIC_STATE("traffic_state", Channel.TRAFFIC_STATE),
    TRAFFIC_UPDATE("traffic_update", Channel.TRAFFIC_STATE),
    TRAFFIC_POLL("traffic_poll", Channel.TRAFFIC_REQUEST),
    TRAIN_SETTINGS("train_settings", Channel.SETTINGS),
    TRAIN_CAPTURE("train_capture", Channel.CAPTURE),
    TRAIN_EDITOR_ACTION("train_editor_action", Channel.EDIT_ACTION),
    TRAIN_EDITOR_ACK("train_editor_ack", Channel.EDIT_REPLY),
    TRAIN_EDITOR_STATE("train_editor_state", Channel.EDIT_STATE),
    TRAIN_CAPTURE_CORNER("train_capture_corner", Channel.CAPTURE_CORNER),
    TRAIN_EXPANSION_CORNER("train_expansion_corner", Channel.EXPANSION_CORNER);

    private static final Map<ResourceLocation, NetworkProtocol> BY_ID = new HashMap<>();

    static {
        for (var protocol : values()) {
            if (BY_ID.put(protocol.id, protocol) != null)
                throw new IllegalStateException("Duplicate protocol " + protocol.id);
        }
    }

    private final ResourceLocation id;
    final Channel channel;

    NetworkProtocol(String path, Channel channel) {
        id = ResourceLocation.fromNamespaceAndPath(Skyrail_on_call.ID, path);
        this.channel = channel;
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
