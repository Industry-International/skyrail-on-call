package com.xkmxz.skyrail_on_call.train.state;

import com.xkmxz.skyrail_on_call.config.Config;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.Item;

public record ClaimCost(Item item, int count) {
    public static final int MAX_PAYMENT_SLOTS = 36;

    public static ClaimCost configuredDefault() {
        return new ClaimCost(BuiltInRegistries.ITEM.get(Config.claimCostItem()), Config.claimCostCount());
    }
}
