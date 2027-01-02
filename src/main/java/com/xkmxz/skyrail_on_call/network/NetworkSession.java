package com.xkmxz.skyrail_on_call.network;

import net.neoforged.neoforge.common.extensions.ICommonPacketListener;

/** 每个游戏阶段监听器拥有一个会话，所有访问均在对应逻辑主线程上。 */
public class NetworkSession {
    private final ICommonPacketListener listener;
    private final long monitorInterval;
    private long lastMonitor;
    private boolean requested;

    public NetworkSession(ICommonPacketListener listener) {
        this.listener = listener;
        // 客户端多留 50 ms，减少网络抖动导致的服务端拒绝。
        monitorInterval = listener.flow().isClientbound() ? 550_000_000L : 500_000_000L;
    }

    // 直接查询 NeoForge 协商表，通道更新后无需同步另一份能力缓存。
    public boolean supports(NetworkProtocol protocol) {
        return protocol.available(listener);
    }

    public boolean navigationPatch() {
        return supports(NetworkProtocol.NAV_PATCH) && supports(NetworkProtocol.NAV_RESYNC);
    }

    public boolean resumeHistory() {
        return supports(NetworkProtocol.MONITOR_RESUME) && supports(NetworkProtocol.MONITOR_RESUMED);
    }

    public boolean trafficOverview() {
        return supports(NetworkProtocol.TRAFFIC_REQUEST) && supports(NetworkProtocol.TRAFFIC_STATE);
    }

    public boolean diagnostics() {
        return supports(NetworkProtocol.DIAGNOSTICS_REQUEST) && supports(NetworkProtocol.DIAGNOSTICS_STATE);
    }

    public boolean trafficPoll() {
        return supports(NetworkProtocol.TRAFFIC_POLL) && supports(NetworkProtocol.TRAFFIC_UPDATE);
    }

    public boolean reuseCatalog() {
        return supports(NetworkProtocol.GENERATION_CONDITIONAL) && supports(NetworkProtocol.GENERATION_WEIGHTS);
    }

    public boolean savePatch() {
        return supports(NetworkProtocol.GENERATION_PATCH) && supports(NetworkProtocol.GENERATION_SAVED);
    }

    /** 历史与流量共用一个请求窗口，拒绝时不延长窗口。 */
    public boolean throttleMonitor() {
        long now = System.nanoTime();
        if (requested && now - lastMonitor < monitorInterval) return true;
        requested = true;
        lastMonitor = now;
        return false;
    }
}
