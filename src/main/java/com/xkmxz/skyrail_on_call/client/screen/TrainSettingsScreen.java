package com.xkmxz.skyrail_on_call.client.screen;

import static com.xkmxz.skyrail_on_call.client.screen.ClaimGui.*;

import com.xkmxz.skyrail_on_call.config.Config;
import com.xkmxz.skyrail_on_call.server.menu.TrainSettingsMenu;
import com.xkmxz.skyrail_on_call.server.menu.TrainSettingsPayload;
import javax.annotation.Nonnull;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.neoforged.neoforge.network.PacketDistributor;

final class TrainSettingsScreen extends AbstractContainerScreen<TrainSettingsMenu> {
    private static final int FOOTER_TOP = 195;
    private static final int ACTION_Y = FOOTER_TOP + 5;

    private MetalButton stopButton;
    private MetalButton skipButton;
    private MetalButton minus;
    private MetalButton plus;
    private MetalButton forwardButton;
    private MetalButton reverseButton;
    private MetalButton apply;
    private EditBox seconds;
    private String draft;
    private boolean skip;
    private boolean reverse;

    TrainSettingsScreen(TrainSettingsMenu menu, Inventory inventory, Component trainName) {
        super(menu, inventory, trainName);
        imageWidth = 276;
        imageHeight = FOOTER_TOP + 26;
        draft = Integer.toString(menu.seconds());
        skip = menu.skip();
        reverse = menu.reverse();
    }

    @Override
    protected void init() {
        super.init();
        stopButton = button(138, 78, 59, label("stop"), () -> mode(false));
        skipButton = button(201, 78, 61, label("skip"), () -> mode(true));
        minus = button(160, 106, 17, Component.literal("-"), () -> adjust(-1));
        plus = button(245, 106, 17, Component.literal("+"), () -> adjust(1));
        seconds = new EditBox(font, leftPos + 183, topPos + 109, 37, 13, label("seconds"));
        seconds.setMaxLength(3);
        seconds.setBordered(false);
        seconds.setFilter(value -> value.chars().allMatch(c -> c >= '0' && c <= '9'));
        seconds.setValue(draft);
        seconds.setResponder(value -> {
            draft = value;
            refresh();
        });
        addRenderableWidget(seconds);
        forwardButton = button(138, 153, 59, label("forward"), () -> direction(false));
        reverseButton = button(201, 153, 61, label("reverse"), () -> direction(true));
        button(166, ACTION_Y, 42, label("cancel"), this::onClose);
        if (menu.hasNavigation()) {
            button(8, ACTION_Y, 90, Component.translatable("skyrail_on_call.nav.title"), () -> {
                if (minecraft != null && minecraft.gameMode != null) minecraft.gameMode.handleInventoryButtonClick(menu.containerId, 0);
            });
        }
        apply = button(213, ACTION_Y, 54, label("apply"), () -> {
            int value = value();
            if (value > 0) {
                PacketDistributor.sendToServer(new TrainSettingsPayload(menu.containerId, value, skip, reverse));
            }
        });
        apply.color = AMBER;
        refresh();
    }

    private MetalButton button(int x, int y, int w, Component caption, Runnable action) {
        return addRenderableWidget(new MetalButton(leftPos + x, topPos + y, w, 17, caption, METAL, action));
    }

    private void mode(boolean skip) {
        this.skip = skip;
        if (skip && value() == 0) {
            seconds.setValue(Integer.toString(menu.seconds()));
        }
        refresh();
    }

    private void adjust(int step) {
        int current = value();
        seconds.setValue(Integer.toString(Math.clamp((current > 0 ? current : menu.seconds()) + step,
            1, Config.MAX_STATION_STOP_SECONDS)));
    }

    private void direction(boolean reverse) {
        this.reverse = reverse;
        refresh();
    }

    private int value() {
        int value = draft.isEmpty() ? 0 : Integer.parseInt(draft);
        return value <= Config.MAX_STATION_STOP_SECONDS ? value : 0;
    }

    private void refresh() {
        stopButton.color = skip ? METAL : AMBER;
        skipButton.color = skip ? AMBER : METAL;
        forwardButton.color = reverse ? METAL : AMBER;
        reverseButton.color = reverse ? AMBER : METAL;
        seconds.setEditable(!skip);
        if (skip) {
            seconds.setFocused(false);
        }
        minus.active = !skip;
        plus.active = !skip;
        apply.active = value() > 0;
    }

    @Override
    protected void renderBg(@Nonnull GuiGraphics g, float delta, int mouseX, int mouseY) {
        int x = leftPos;
        int y = topPos;
        panel(g, x, y, imageWidth, imageHeight, DARK, true);
        panel(g, x, y, imageWidth, 22, METAL, false);
        panel(g, x + 6, y + 27, 264, 23, BRONZE, true);
        panel(g, x + 6, y + 55, 264, 121, WELL, true);
        panel(g, x + 181, y + 106, 60, 17, 0xFF222221, true);
        panel(g, x, y + FOOTER_TOP, imageWidth, imageHeight - FOOTER_TOP, METAL, false);
        g.hLine(x + 13, x + 262, y + 73, 0xFF5D5B50);
        g.hLine(x + 13, x + 262, y + 100, 0xFF4D4B43);
        g.hLine(x + 13, x + 262, y + 146, 0xFF4D4B43);
        text(g, font, label("title"), x + 8, y + 7, 220, INK);
        text(g, font, Component.translatable("key.keyboard.escape"), x + 247, y + 7, 22, INK);
        text(g, font, title, x + 13, y + 34, 176, AMBER);
        var ownership = label(menu.claimed() ? "claimed" : "temporary");
        text(g, font, ownership, x + 262 - font.width(ownership), y + 34, 70, TEXT);
        text(g, font, label("group"), x + 13, y + 61, 248, AMBER);
        text(g, font, label("mode"), x + 13, y + 83, 118, TEXT);
        text(g, font, label("seconds"), x + 13, y + 111, 142, skip ? MUTED : TEXT);
        text(g, font, label("unit"), x + 221, y + 111, 17, MUTED);
        text(g, font, label(value() == 0 ? "range" : skip ? "skip_hint" : "stop_hint"),
            x + 13, y + 129, 249, MUTED);
        text(g, font, label("direction"), x + 13, y + 158, 118, TEXT);
        text(g, font, label(menu.claimed() ? "persist" : "session"), x + 8, y + 181, imageWidth - 16, MUTED);
    }

    @Override
    protected void renderLabels(@Nonnull GuiGraphics g, int mouseX, int mouseY) {}

    @Override
    public boolean keyPressed(int key, int scanCode, int modifiers) {
        if (seconds.isFocused() && key != org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE) {
            seconds.keyPressed(key, scanCode, modifiers);
            return true;
        }
        return super.keyPressed(key, scanCode, modifiers);
    }

    private static Component label(String key) {
        return Component.translatable("skyrail_on_call.station.settings." + key);
    }
}
