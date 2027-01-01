package com.xkmxz.skyrail_on_call.client.screen;

import com.simibubi.create.foundation.gui.AllGuiTextures;
import javax.annotation.Nonnull;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;

final class ClaimGui {
    static final int INVENTORY_WIDTH = 176;
    static final int DARK = 0xFF363635;
    static final int WELL = 0xFF2E2E2D;
    static final int METAL = 0xFFC4C4C4;
    static final int BLUE = 0xFF8AA3CF;
    static final int AMBER = 0xFFE7B75E;
    static final int BRONZE = 0xFF503824;
    static final int RED = 0xFF89483C;
    static final int INK = 0xFF191919;
    static final int TEXT = 0xFFF4EEDF;
    static final int MUTED = 0xFFC2BEB1;
    static final int GREEN = 0xFFB7D889;

    static Component label(String key, Object... args) {
        return Component.translatable("skyrail_on_call.claim." + key, args);
    }

    static void panel(GuiGraphics g, int x, int y, int w, int h, int color, boolean inset) {
        g.fill(x, y, x + w, y + h, INK);
        g.fill(x + 1, y + 1, x + w - 1, y + h - 1, color);
        int light = inset ? 0xFF515151 : 0xFFF0F0F0;
        int shade = inset ? 0xFF83837E : 0xFF767676;
        g.fill(x + 1, y + 1, x + w - 1, y + 2, light);
        g.fill(x + 1, y + 2, x + 2, y + h - 1, light);
        g.fill(x + 2, y + h - 2, x + w - 1, y + h - 1, shade);
        g.fill(x + w - 2, y + 2, x + w - 1, y + h - 2, shade);
    }

    static void metalWindow(GuiGraphics g, int x, int y, int w, int h, int titleColor) {
        panel(g, x, y, w, h, DARK, true);
        panel(g, x, y, w, 22, titleColor, false);
        panel(g, x, y + h - 30, w, 30, METAL, false);
    }

    static void slot(GuiGraphics g, int x, int y, int size, boolean material) {
        panel(g, x, y, size, size, material ? 0xFF785A37 : 0xFF888888, true);
    }

    static void inventory(GuiGraphics g, int x, int y, int height) {
        panel(g, x, y, INVENTORY_WIDTH, height, METAL, false);
        AllGuiTextures.PLAYER_INVENTORY.render(g, x + (INVENTORY_WIDTH - AllGuiTextures.PLAYER_INVENTORY.getWidth()) / 2, y + 1);
    }

    static void text(GuiGraphics g, Font font, Component text, int x, int y, int width, int color) {
        var line = font.width(text) <= width ? text.getVisualOrderText()
            : Component.literal(font.plainSubstrByWidth(text.getString(), Math.max(0, width - font.width("…"))) + "…")
                .getVisualOrderText();
        g.drawString(font, line, x, y, color, false);
    }

    static class MetalButton extends Button {
        int color;

        MetalButton(int x, int y, int width, int height, Component label, int color, Runnable action) {
            super(x, y, width, height, label, button -> action.run(), DEFAULT_NARRATION);
            this.color = color;
        }

        void describe(Component description) {
            setTooltip(Tooltip.create(description));
        }

        @Override
        protected void renderWidget(@Nonnull GuiGraphics g, int mouseX, int mouseY, float partialTick) {
            int fill = !active ? 0xFF777777 : isHoveredOrFocused() && color == METAL ? 0xFFE0DFD7 : color;
            panel(g, getX(), getY(), width, height, fill, !active);
            if (active && isHoveredOrFocused()) {
                g.renderOutline(getX(), getY(), width, height, 0xFFF9D98B);
            }
            Font font = Minecraft.getInstance().font;
            int textWidth = Math.min(font.width(getMessage()), width - 8);
            text(g, font, getMessage(), getX() + (width - textWidth) / 2, getY() + (height - 8) / 2,
                width - 8, active && (color == RED || color == BRONZE || color == WELL) ? TEXT : INK);
        }
    }

    private ClaimGui() {}
}
