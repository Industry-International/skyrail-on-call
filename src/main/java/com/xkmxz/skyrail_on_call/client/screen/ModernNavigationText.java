package com.xkmxz.skyrail_on_call.client.screen;

import com.xkmxz.skyrail_on_call.client.config.ClientConfig;
import icyllis.modernui.mc.ModernUIMod;
import icyllis.modernui.mc.text.TextLayoutEngine;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.util.FormattedCharSequence;
import net.neoforged.fml.ModList;

final class ModernNavigationText {
    static boolean installed() {
        return ModList.get().isLoaded("modernui");
    }

    static boolean available() {
        return installed() && ModernUIMod.isTextEngineEnabled();
    }

    static void draw(GuiGraphics graphics, Font font, FormattedCharSequence text, int color) {
        if (ClientConfig.modernUiNavigationText() && available()) {
            graphics.flush();
            TextLayoutEngine.getInstance().getTextRenderer().drawText(text, 0, 0, color, false,
                graphics.pose().last().pose(), graphics.bufferSource(), Font.DisplayMode.NORMAL, 0, LightTexture.FULL_BRIGHT);
            graphics.flush();
        } else {
            graphics.drawString(font, text, 0, 0, color, false);
        }
    }

    private ModernNavigationText() {}
}
