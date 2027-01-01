package com.xkmxz.skyrail_on_call.server.train.runtime;

import net.minecraft.server.MinecraftServer;

/** 仅在服务端 Post 阶段采样，避免与 Create 移动前的世界时间混用。 */
public final class TrainTickContext {
    private int tick;
    private long gameTime;

    void update(MinecraftServer server) {
        tick = server.getTickCount();
        gameTime = server.overworld().getGameTime();
    }

    public int tick() {
        return tick;
    }

    public long gameTime() {
        return gameTime;
    }
}
