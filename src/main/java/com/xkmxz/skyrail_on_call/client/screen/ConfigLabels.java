package com.xkmxz.skyrail_on_call.client.screen;

import net.minecraft.network.chat.Component;

final class ConfigLabels {
    static Component label(String key, Object... arguments) {
        return Component.translatable("skyrail_on_call.config_screen." + key, arguments);
    }

    private ConfigLabels() {}
}
