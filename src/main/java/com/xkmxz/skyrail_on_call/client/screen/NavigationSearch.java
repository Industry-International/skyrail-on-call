package com.xkmxz.skyrail_on_call.client.screen;

import com.xkmxz.skyrail_on_call.client.config.ClientConfig;
import java.util.function.Consumer;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.components.Renderable;
import net.minecraft.client.gui.narration.NarratableEntry;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import net.neoforged.fml.ModList;

interface NavigationSearch extends GuiEventListener, Renderable, NarratableEntry {
    enum Availability { AVAILABLE, MISSING, UNSUPPORTED }

    static Availability availability() {
        var info = ModList.get().getModContainerById("ldlib2");
        if (info.isEmpty()) return Availability.MISSING;
        return info.get().getModInfo().getVersion().toString().equals("2.2.53")
            ? Availability.AVAILABLE : Availability.UNSUPPORTED;
    }

    static NavigationSearch create(Screen screen, Player player, int width, int height,
                                   int x, int y, int fieldWidth, Component hint, String value,
                                   Consumer<String> onChanged) {
        if (!ClientConfig.ldlib2NavigationControls() || availability() != Availability.AVAILABLE) return null;
        return new LdlibNavigationSearch(screen, player, width, height, x, y, fieldWidth, hint, value, onChanged);
    }

    void setVisible(boolean visible);

    void remove();
}
