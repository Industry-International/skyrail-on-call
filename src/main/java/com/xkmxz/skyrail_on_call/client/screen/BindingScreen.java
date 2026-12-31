package com.xkmxz.skyrail_on_call.client.screen;

import static com.xkmxz.skyrail_on_call.client.screen.ClaimGui.*;

import com.xkmxz.skyrail_on_call.server.callsign.BindingActions;
import com.xkmxz.skyrail_on_call.server.menu.BindingMenu;
import javax.annotation.Nonnull;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;

final class BindingScreen extends AbstractContainerScreen<BindingMenu> {
    private static final int GOLD = 0xFFF4CD76;
    private boolean confirming;

    BindingScreen(BindingMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
    }

    @Override
    protected void init() {
        imageWidth = confirming ? 214 : 232;
        imageHeight = confirming ? 120 : 160;
        super.init();
        int y = topPos + imageHeight - 27;
        if (confirming) {
            addRenderableWidget(new MetalButton(leftPos + 9, y, 52, 18, CommonComponents.GUI_CANCEL, METAL,
                () -> confirm(false)));
            addRenderableWidget(new MetalButton(leftPos + imageWidth - 89, y, 80, 18, BindingActions.text("confirm"),
                GOLD, () -> {
                    if (minecraft != null && minecraft.gameMode != null) minecraft.gameMode.handleInventoryButtonClick(menu.containerId, 0);
                }));
        } else {
            addRenderableWidget(new MetalButton(leftPos + 104, y, 66, 18, BindingActions.text("unlink"),
                METAL, () -> confirm(true)));
            addRenderableWidget(new MetalButton(leftPos + 175, y, 48, 18, BindingActions.text("close"), GOLD, this::onClose));
        }
    }

    private void confirm(boolean value) {
        confirming = value;
        rebuildWidgets();
    }

    @Override
    protected void renderBg(GuiGraphics g, float partialTick, int mouseX, int mouseY) {
        g.fill(leftPos, topPos, leftPos + imageWidth, topPos + imageHeight, 0xFF242421);
        panel(g, leftPos, topPos, imageWidth, 23, METAL, false);
        g.renderOutline(leftPos, topPos, imageWidth, imageHeight, GOLD);
    }

    @Override
    protected void renderLabels(@Nonnull GuiGraphics g, int mouseX, int mouseY) {
        text(g, font, confirming ? BindingActions.text("question") : title, 9, 8, imageWidth - 18, INK);
        if (confirming) {
            text(g, font, menu.signName, 9, 34, 88, GOLD);
            g.drawCenteredString(font, "↔", imageWidth / 2, 34, GOLD);
            text(g, font, menu.platformName, 118, 34, 87, GOLD);
            g.drawWordWrap(font, BindingActions.text(menu.restoresTrack ? "restore" : "unassigned"),
                9, 53, imageWidth - 18, TEXT);
        } else {
            row(g, 32, "sign", menu.signName, menu.sign);
            row(g, 80, "platform", menu.platformName, menu.platform);
            g.drawCenteredString(font, "↕", imageWidth / 2, 71, GOLD);
            g.fill(10, 140, 15, 145, GREEN);
            text(g, font, BindingActions.text("linked"), 20, 138, 80, GREEN);
        }
    }

    private void row(GuiGraphics g, int y, String label, Component name, BlockPos pos) {
        g.fill(9, y, imageWidth - 9, y + 38, 0xFF191A17);
        g.renderOutline(9, y, imageWidth - 18, 38, 0xFF514E43);
        text(g, font, BindingActions.text(label), 16, y + 15, 56, GOLD);
        text(g, font, name, 76, y + 7, 140, TEXT);
        text(g, font, Component.literal(pos.toShortString()), 76, y + 22, 140, MUTED);
    }
}
