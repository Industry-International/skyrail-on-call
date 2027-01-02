package com.xkmxz.skyrail_on_call.network;

import net.neoforged.neoforge.common.extensions.ICommonPacketListener;

/** 每个游戏阶段监听器拥有一个会话，所有访问均在对应逻辑主线程上。 */
public class NetworkSession {
    private final long monitorInterval;
    private long lastMonitor;
    private boolean requested;

    public NetworkSession(ICommonPacketListener listener) {
        // 客户端多留 50 ms，减少网络抖动导致的服务端拒绝。
        monitorInterval = listener.flow().isClientbound() ? 550_000_000L : 500_000_000L;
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
