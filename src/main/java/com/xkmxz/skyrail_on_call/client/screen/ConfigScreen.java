package com.xkmxz.skyrail_on_call.client.screen;

import static com.xkmxz.skyrail_on_call.client.screen.ConfigLabels.label;

import javax.annotation.Nonnull;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.network.chat.Style;

abstract class ConfigScreen extends Screen {
    static final int AMBER = 0xFFE4B757;
    static final int BRONZE = 0xFF513923;
    static final int METAL = 0xFFBAB9B0;
    static final int INK = 0xFF171511;
    static final int TEXT = 0xFFF5EBDD;
    static final int MUTED = 0xFFCCBDA4;
    static final int GREEN = 0xFFA7D887;
    static final int RED = 0xFF89483C;
    static final int FRAME_WIDTH = 432;
    static final int FRAME_HEIGHT = 273;
    static final int STEEL = 0xFFBAB9B0;
    static final int SURFACE = 0xFF25241F;
    static final int CARD = 0xFF302D26;
    static final int RULE = 0xFF50483B;
    private float scale, originX, originY;

    ConfigScreen(Component title) {
        super(title);
    }

    @Override
    protected final void init() {
        float fit = Math.min((width - 8f) / FRAME_WIDTH, (height - 8f) / FRAME_HEIGHT);
        scale = Math.min(fit, (float) Math.sqrt(fit));
        originX = (width - FRAME_WIDTH * scale) / 2;
        originY = (height - FRAME_HEIGHT * scale) / 2;
        layoutScreen();
    }

    protected abstract void layoutScreen();

    private static final Style REGULAR = Style.EMPTY.withFont(ResourceLocation.fromNamespaceAndPath("skyrail_on_call", "config"));
    private static final Style BOLD = Style.EMPTY.withFont(ResourceLocation.fromNamespaceAndPath("skyrail_on_call", "config_bold"));

    static Component styled(Component value, boolean bold) {
        return Component.empty().setStyle(bold ? BOLD : REGULAR).append(value);
    }

    static void text(GuiGraphics g, Font font, Component value, int x, int y, int width, int color) {
        float size = y == 37 || y == 7 && x == 10 ? 1.23f : 0.88f;
        drawText(g, font, value, x, y, width, color, size, size > 1);
    }

    static void drawText(GuiGraphics g, Font font, Component value, int x, int y, int width, int color, float size, boolean bold) {
        value = styled(value, bold);
        float fit = (float) width / Math.max(1, font.width(value));
        size = size < 0.73f ? size : Math.clamp(fit, 0.73f, size);
        g.pose().pushPose();
        g.pose().translate(x, y, 0);
        g.pose().scale(size, size, 1);
        int room = (int) (width / size);
        if (font.width(value) > room) {
            var shortened = font.substrByWidth(value, Math.max(0, room - font.width("…")));
            g.drawString(font, net.minecraft.locale.Language.getInstance().getVisualOrder(shortened), 0, 0, color, false);
            g.drawString(font, "…", font.width(shortened), 0, color, false);
        } else g.drawString(font, value, 0, 0, color, false);
        g.pose().popPose();
    }

    void drawCategoryScroll(GuiGraphics g, int offset) {
        int count = ModConfigScreen.Page.values().length;
        int visible = ModConfigScreen.Page.VISIBLE;
        if (count <= visible) return;
        int height = 211 * visible / count;
        int top = 31 + (211 - height) * offset / (count - visible);
        g.fill(77, 31, 80, 242, INK);
        g.fill(78, top, 80, top + height, METAL);
    }

    void drawNavigation(GuiGraphics g, String section) {
        var pages = ModConfigScreen.Page.values();
        int offset = 0;
        for (var entry : pages) {
            if (section.equals(entry.key)) offset = Math.max(0, entry.ordinal() + 1 - ModConfigScreen.Page.VISIBLE);
        }
        drawCategoryScroll(g, offset);
        for (int i = offset; i < offset + ModConfigScreen.Page.VISIBLE; i++) {
            var entry = pages[i];
            int color = section.equals(entry.key) ? AMBER : BRONZE;
            new ModConfigScreen.ConfigButton(10, entry.top(offset), 66, 17, label(entry.key), color, () -> {})
                .render(g, -1, -1, 0);
        }
    }

    protected double designX(double value) { return (value - originX) / scale; }
    protected double designY(double value) { return (value - originY) / scale; }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        return super.mouseClicked(designX(mx), designY(my), button);
    }

    @Override
    public boolean mouseReleased(double mx, double my, int button) {
        return super.mouseReleased(designX(mx), designY(my), button);
    }

    @Override
    public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        return super.mouseDragged(designX(mx), designY(my), button, dx / scale, dy / scale);
    }

    @Override
    public void mouseMoved(double mx, double my) {
        super.mouseMoved(designX(mx), designY(my));
    }

    @Override
    public void render(@Nonnull GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.renderBackground(graphics, mouseX, mouseY, partialTick);
        graphics.pose().pushPose();
        graphics.pose().translate(originX, originY, 0);
        graphics.pose().scale(scale, scale, 1);
        super.render(graphics, (int) Math.floor(designX(mouseX)), (int) Math.floor(designY(mouseY)), partialTick);
        graphics.pose().popPose();
    }

}
