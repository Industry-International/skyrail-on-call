package com.xkmxz.skyrail_on_call.network;

import net.minecraft.core.GlobalPos;
import net.minecraft.nbt.CompoundTag;
import net.neoforged.neoforge.common.extensions.ICommonPacketListener;

/** 每个游戏阶段监听器拥有一个会话，所有访问均在对应逻辑主线程上。 */
public class NetworkSession {
    private final long monitorInterval;
    private long lastMonitor;
    private boolean requested;
    private long configWindow;
    private int configReads;
    private long lastConfigWrite;

    public boolean throttleConfig(boolean saving) {
        long now = System.nanoTime();
        if (saving) {
            if (lastConfigWrite != 0 && now - lastConfigWrite < 1_000_000_000L) return true;
            lastConfigWrite = now;
            return false;
        }
        if (configReads == 0 || now - configWindow >= 1_000_000_000L) {
            configWindow = now;
            configReads = 0;
        }
        if (configReads >= 2) return true;
        configReads++;
        return false;
    }
    private long signSequence;
    private long signToken;
    private GlobalPos sign;
    private CompoundTag signBase;

    public long nextSignToken() {
        return ++signSequence;
    }

    public long signToken(GlobalPos origin) {
        return origin.equals(sign) ? signToken : 0;
    }

    public CompoundTag signBase(long token) {
        return token != 0 && token == signToken ? signBase : null;
    }

    // 只保留最近一次打开时的公共显示字段，权限、行程和确认操作必须重新同步。
    public void rememberSign(GlobalPos origin, long token, CompoundTag state) {
        var base = new CompoundTag();
        for (String key : java.util.List.of("Stations", "Dimension", "Origin", "Center", "Source", "PickupName")) {
            var value = state.get(key);
            if (value != null) base.put(key, value);
        }
        sign = origin;
        signToken = token;
        signBase = base;
    }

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
