package com.xkmxz.skyrail_on_call.server.train.runtime;

/** IDLE 允许刻间命令和玩家输入。MOVEMENT、TRAVEL 是可嵌套的 Create 回调。 */
public enum TrainPhase {
    IDLE, PREPARE, CREATE_TICK, MOVEMENT, TRAVEL, INDEX, TRAFFIC, LIFECYCLE,
    NAVIGATION, DRIVING, PHYSICS, FINISH, STOPPING;

    boolean outsideCreate() {
        return this != CREATE_TICK && this != MOVEMENT && this != TRAVEL && this != IDLE;
    }
}
