package com.xkmxz.skyrail_on_call.server.train.network;

import com.xkmxz.skyrail_on_call.server.train.runtime.TrainChange;

/** 所有变更必须明确选择同步范围。注册和移除在业务提交点立即发布。 */
public enum TrainSyncPolicy {
    LOCAL, SELECTED, LIST, OWNER, ADD, REMOVE;

    public static TrainSyncPolicy forChange(TrainChange change) {
        return switch (change) {
            case POSITION, PROTECTION -> LOCAL;
            case ROUTE, SIGNAL, NAVIGATION, STATION -> SELECTED;
            case REGISTERED, REPLACED, REMOVED, IDENTITY -> LIST;
            case OWNER -> OWNER;
            case SPAWN, FORMATION -> ADD;
            case REMOVE -> REMOVE;
        };
    }
}
