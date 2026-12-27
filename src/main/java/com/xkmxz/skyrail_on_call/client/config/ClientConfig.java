package com.xkmxz.skyrail_on_call.client.config;

import com.xkmxz.skyrail_on_call.Skyrail_on_call;
import com.xkmxz.skyrail_on_call.client.screen.ModConfigScreen;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;

@Mod(value = Skyrail_on_call.ID, dist = Dist.CLIENT)
public final class ClientConfig {
    public ClientConfig(ModContainer container) {
        container.registerExtensionPoint(IConfigScreenFactory.class,
            (mod, parent) -> new ModConfigScreen(parent));
    }
}
