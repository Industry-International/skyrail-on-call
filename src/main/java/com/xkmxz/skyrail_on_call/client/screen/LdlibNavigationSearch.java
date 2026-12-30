package com.xkmxz.skyrail_on_call.client.screen;

import com.lowdragmc.lowdraglib2.gui.ui.ModularUI;
import com.lowdragmc.lowdraglib2.gui.ui.UI;
import com.lowdragmc.lowdraglib2.gui.ui.UIElement;
import com.lowdragmc.lowdraglib2.gui.ui.elements.TextField;
import dev.vfyjxf.taffy.style.TaffyPosition;
import java.util.function.Consumer;
import javax.annotation.Nonnull;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.narration.NarratedElementType;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;

final class LdlibNavigationSearch implements NavigationSearch {
    private final ModularUI ui;
    private final int x;
    private final int y;
    private final int width;
    private final TextField field;
    private final Component hint;
    private boolean focused;

    LdlibNavigationSearch(Screen screen, Player player, int screenWidth, int screenHeight,
                          int x, int y, int width, Component hint, String value, Consumer<String> onChanged) {
        this.x = x;
        this.y = y;
        this.width = width;
        this.hint = hint;
        var root = new UIElement();
        root.layout(l -> l.positionType(TaffyPosition.ABSOLUTE).left(0).top(0)
            .width(screenWidth).height(screenHeight));
        field = new TextField();
        field.layout(l -> l.positionType(TaffyPosition.ABSOLUTE).left(x).top(y).width(width).height(32)
            .paddingLeft(12).paddingRight(8));
        field.textFieldStyle(s -> s.placeholder(hint).fontSize(13)
            .textColor(0xFF565747).cursorColor(0xFF2F382F).textShadow(false));
        field.style(s -> s.background((g, mx, my, left, top, w, h, partial) ->
            NavigationScreen.bevel(g, Math.round(left), Math.round(top), Math.round(w), Math.round(h),
                0xFF716E5D, 0xFFF5EFDD, 0xFFF5EFDD, 1)));
        field.setTextRegexValidator("(?s).{0,64}");
        field.setText(value);
        field.setTextResponder(onChanged);
        root.addChild(field);
        ui = ModularUI.of(UI.of(root), player);
        ui.setScreen(screen);
        ui.init(screenWidth, screenHeight);
    }

    @Override
    public boolean isMouseOver(double mouseX, double mouseY) {
        return field.isDisplayed() && mouseX >= x && mouseX < x + width && mouseY >= y && mouseY < y + 32;
    }

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        if (!isMouseOver(x, y)) return false;
        ui.refreshHoveredElement((float) x, (float) y);
        ui.getWidget().mouseClicked(x, y, button);
        return true;
    }

    @Override
    public boolean mouseReleased(double x, double y, int button) {
        ui.refreshHoveredElement((float) x, (float) y);
        return ui.getWidget().mouseReleased(x, y, button);
    }

    @Override
    public boolean mouseDragged(double x, double y, int button, double dx, double dy) {
        return ui.getWidget().mouseDragged(x, y, button, dx, dy);
    }

    @Override
    public boolean keyPressed(int key, int scan, int modifiers) {
        return ui.getWidget().keyPressed(key, scan, modifiers);
    }

    @Override
    public boolean charTyped(char character, int modifiers) {
        return ui.getWidget().charTyped(character, modifiers);
    }

    @Override
    public void setFocused(boolean focused) {
        this.focused = focused;
        if (!focused) ui.clearFocus();
    }

    @Override
    public boolean isFocused() {
        return focused;
    }

    @Override
    @Nonnull
    public NarrationPriority narrationPriority() {
        return focused ? NarrationPriority.FOCUSED : NarrationPriority.NONE;
    }

    @Override
    public void updateNarration(NarrationElementOutput output) {
        output.add(NarratedElementType.TITLE, hint);
    }

    @Override
    public void render(@Nonnull GuiGraphics graphics, int mouseX, int mouseY, float partial) {
        ui.getWidget().render(graphics, mouseX, mouseY, partial);
    }

    @Override
    public void setVisible(boolean visible) {
        field.setDisplay(visible);
        if (!visible && focused) setFocused(false);
    }

    @Override
    public void remove() {
        ui.onRemoved();
    }
}
