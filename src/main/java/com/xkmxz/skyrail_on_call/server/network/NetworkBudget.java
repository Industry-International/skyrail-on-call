package com.xkmxz.skyrail_on_call.server.network;

/** 主线程按刻补充额度。允许优先包透支，后续补充先偿还欠额。 */
final class NetworkBudget {
    private int lastTick;
    private long capacity;
    private long balance;

    void refresh(int tick, long income, long limit) {
        if (income == 0) {
            capacity = balance = 0;
        } else if (capacity == 0) {
            capacity = balance = limit;
        } else {
            capacity = limit;
            balance = Math.min(limit, balance + Math.max(0, tick - lastTick) * income);
        }
        lastTick = tick;
    }

    boolean blocked(long cost) {
        return cost > 0 && capacity > 0 && balance < Math.min(cost, capacity);
    }

    boolean oversized(long cost) {
        return capacity > 0 && cost > capacity;
    }

    void charge(long cost) {
        if (capacity > 0) balance -= cost;
    }
}
