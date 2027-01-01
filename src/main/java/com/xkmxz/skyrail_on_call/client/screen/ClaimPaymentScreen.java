package com.xkmxz.skyrail_on_call.client.screen;

import static com.xkmxz.skyrail_on_call.client.screen.ClaimGui.*;

import com.xkmxz.skyrail_on_call.Skyrail_on_call;
import com.xkmxz.skyrail_on_call.server.menu.ClaimMenuTypes;
import com.xkmxz.skyrail_on_call.server.menu.ClaimPaymentMenu;
import javax.annotation.Nonnull;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;

@EventBusSubscriber(modid = Skyrail_on_call.ID, value = Dist.CLIENT)
public final class ClaimPaymentScreen extends AbstractContainerScreen<ClaimPaymentMenu> {
    private MetalButton confirm;

    @SubscribeEvent
    public static void register(RegisterMenuScreensEvent event) {
        event.register(ClaimMenuTypes.BINDING.get(), BindingScreen::new);
        event.register(ClaimMenuTypes.PAYMENT.get(), ClaimPaymentScreen::new);
        event.register(ClaimMenuTypes.MANAGEMENT.get(), ClaimManagementScreen::new);
        event.register(ClaimMenuTypes.TRAIN_SETTINGS.get(), TrainSettingsScreen::new);
        event.register(ClaimMenuTypes.NAVIGATION.get(), NavigationScreen::new);
        event.register(ClaimMenuTypes.TRAIN_CAPTURE.get(), TrainCaptureScreen::new);
        event.register(ClaimMenuTypes.TRAIN_EDITOR.get(), TrainEditorScreen::new);
    }

    private ClaimPaymentScreen(ClaimPaymentMenu menu, Inventory inventory, Component trainName) {
        super(menu, inventory, trainName);
        imageWidth = ClaimPaymentMenu.WIDTH;
        imageHeight = menu.inventoryTop() + 77;
    }

    @Override
    protected void init() {
        super.init();
        int y = topPos + menu.actionTop();
        confirm = addRenderableWidget(new MetalButton(leftPos + imageWidth - 103, y, 97, 19,
            label("confirm_payment"), AMBER, () -> sendAction(ClaimPaymentMenu.CONFIRM)));
        confirm.describe(label("submit_hint"));
        if (menu.showsAdmin()) {
            addRenderableWidget(new MetalButton(leftPos + 7, y, 75, 19,
                label("admin_short"), METAL, () -> sendAction(ClaimPaymentMenu.ADMIN)));
        }
    }

    private void sendAction(int action) {
        if (minecraft != null && minecraft.gameMode != null) {
            minecraft.gameMode.handleInventoryButtonClick(menu.containerId, action);
        }
    }

    @Override
    public void render(@Nonnull GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        confirm.active = menu.costItem() != Items.AIR && menu.submitted() >= menu.cost();
        super.render(g, mouseX, mouseY, partialTick);
        renderTooltip(g, mouseX, mouseY);
    }

    @Override
    protected void renderBg(@Nonnull GuiGraphics g, float partialTick, int mouseX, int mouseY) {
        int x = leftPos;
        int y = topPos;
        metalWindow(g, x, y, imageWidth, menu.actionTop() + 25, BLUE);
        panel(g, x + 5, y + 27, imageWidth - 10, 20, BRONZE, true);
        panel(g, x + 5, y + 51, imageWidth - 10, menu.actionTop() - 58, WELL, true);
        int inventoryY = menu.inventoryTop() - 17;
        inventory(g, x + (imageWidth - INVENTORY_WIDTH) / 2, y + inventoryY, imageHeight - inventoryY);
        for (int index = 0; index < menu.slots.size(); index++) {
            var slot = menu.getSlot(index);
            boolean payment = index < menu.paymentSlots();
            slot(g, x + slot.x - 1, y + slot.y - 1, 18, payment);
            if (payment && menu.costItem() != Items.AIR && !slot.hasItem()) {
                g.renderFakeItem(new ItemStack(menu.costItem()), x + slot.x, y + slot.y);
                g.fill(x + slot.x, y + slot.y, x + slot.x + 16, y + slot.y + 16, 0x991F1913);
            }
        }
        int progress = (int) (61L * Math.min(menu.submitted(), menu.cost()) / menu.cost());
        g.fill(x + 10, y + 85, x + 71, y + 88, 0xFF5B564D);
        g.fill(x + 10, y + 85, x + 10 + progress, y + 88, confirm.active ? GREEN : AMBER);
        slot(g, x + 262, y + 60, 29, false);
    }

    @Override
    protected void renderLabels(@Nonnull GuiGraphics g, int mouseX, int mouseY) {
        text(g, font, label("payment_title"), 8, 7, imageWidth - 16, INK);
        text(g, font, title, 10, 33, 187, AMBER);
        text(g, font, label("quota", menu.usedClaims(), menu.claimLimit()), 201, 33, 91, TEXT);
        Component cost = menu.costItem() == Items.AIR
            ? label("invalid_cost") : label("item_count", menu.costItem().getDescription(), menu.cost());
        if (menu.costItem() == Items.AIR) {
            text(g, font, cost, 10, 56, 246, TEXT);
        } else {
            text(g, font, cost, 10, 56, 62, TEXT);
        }
        text(g, font, label("payment_progress", menu.submitted(), menu.cost()), 10, 73, 62,
            confirm.active ? GREEN : AMBER);
        text(g, font, Component.literal("➜"), 250, 70, 12, TEXT);
        text(g, font, Component.literal(confirm.active ? "✓" : "·"), 274, 70, 16, confirm.active ? GREEN : TEXT);
        text(g, font, label("return_materials"), menu.showsAdmin() ? 86 : 9, menu.actionTop() + 6,
            menu.showsAdmin() ? 104 : 182, INK);
        text(g, font, playerInventoryTitle, (imageWidth - INVENTORY_WIDTH) / 2 + 9, menu.inventoryTop() - 12, 157, INK);
    }
}
