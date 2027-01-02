package com.xkmxz.skyrail_on_call.server.train.runtime;

/** 注册表观察和云轨主动发布分开，避免重复发送 Create 自己的注册包。 */
public enum TrainChange {
    REGISTERED, REMOVED, REPLACED, SPAWN, REMOVE, FORMATION,
    OWNER, IDENTITY, NAVIGATION, ROUTE, STATION, SIGNAL, PROTECTION, POSITION
}
