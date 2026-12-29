package com.xkmxz.skyrail_on_call.client.screen;

import static com.xkmxz.skyrail_on_call.client.screen.ClaimGui.*;

import com.xkmxz.skyrail_on_call.server.menu.ClaimMenu;
import com.xkmxz.skyrail_on_call.server.menu.ClaimSearchPayload;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import javax.annotation.Nonnull;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemLore;
import net.neoforged.neoforge.network.PacketDistributor;

final class ClaimManagementScreen extends AbstractContainerScreen<ClaimMenu> {
    private static final int PAGE_BUTTON_Y = 159;
    private static final int FIRST_ACTION_Y = 186;
    private static final int SECOND_ACTION_Y = 208;
    private static final int ACTION_AREA_TOP = 181;
    private static final int STATUS_Y = 235;

    private record Control(MetalButton button, BooleanSupplier visible, BooleanSupplier active) {}
    private final List<Control> controls = new ArrayList<>();
    private EditBox search;

    ClaimManagementScreen(ClaimMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        imageWidth = 308;
        imageHeight = 250;
    }

    @Override
    protected void init() {
        String query = search == null ? menu.search() : search.getValue();
        super.init();
        controls.clear();
        search = addRenderableWidget(new EditBox(font, leftPos + 10, topPos + 51, 92, 15, label("search_input")));
        search.setMaxLength(ClaimSearchPayload.MAX_LENGTH);
        search.setValue(query);
        search.setHint(label("search_input"));
        control("search_submit", 104, 50, 31, METAL, this::submitSearch, this::browsing, () -> true);
        control(menu.isAdmin() ? "all_short" : "mine_short", 8, 31, 62, METAL,
            () -> send(ClaimMenu.LIST), this::browsing, () -> true);
        control("nearby_short", 72, 31, 63, METAL, () -> send(ClaimMenu.NEARBY), this::browsing, () -> true);
        for (int index = 0; index < ClaimMenu.PAGE_SIZE; index++) {
            int row = index;
            control("", 8, 68 + row * 18, 127, WELL, () -> send(row),
                () -> !confirming() && !menu.row(row).isEmpty(), () -> true);
        }
        control("previous_short", 8, PAGE_BUTTON_Y, 20, METAL, () -> send(ClaimMenu.PREVIOUS),
            () -> !confirming(), menu::hasPrevious);
        control("next_short", 115, PAGE_BUTTON_Y, 20, METAL, () -> send(ClaimMenu.NEXT),
            () -> !confirming(), menu::hasNext);
        control("refresh", 8, FIRST_ACTION_Y, menu.isAdmin() || !menu.showsAdmin() ? 116 : 45, METAL,
            () -> send(ClaimMenu.BACK), this::browsing, () -> true);
        control("admin_short", 57, FIRST_ACTION_Y, 67, METAL, () -> send(ClaimMenu.ADMIN),
            () -> browsing() && !menu.isAdmin() && menu.showsAdmin(), () -> true);
        control("release", 129, FIRST_ACTION_Y, 83, METAL, () -> send(ClaimMenu.RELEASE),
            () -> menu.view() == ClaimMenu.View.LIST, this::hasTrain);
        control("delete", 216, FIRST_ACTION_Y, 84, RED, () -> send(ClaimMenu.DELETE),
            () -> menu.view() == ClaimMenu.View.LIST, this::hasTrain);
        control("remote_call", 129, SECOND_ACTION_Y, 83, AMBER, () -> send(ClaimMenu.REMOTE_CALL),
            this::claimedList, this::hasTrain);
        control("navigation", 8, SECOND_ACTION_Y, 116, AMBER, () -> send(ClaimMenu.NAVIGATION),
            this::claimedList, () -> menu.isAdmin() || hasTrain());
        control("emergency_stop", 216, SECOND_ACTION_Y, 84, RED, () -> send(ClaimMenu.EMERGENCY_STOP),
            this::claimedList, this::hasTrain);
        control("pay", 216, FIRST_ACTION_Y, 84, AMBER, () -> send(ClaimMenu.PAY),
            () -> menu.view() == ClaimMenu.View.NEARBY, this::hasTrain);
        control("choose_owner", 129, FIRST_ACTION_Y, 83, METAL, () -> send(ClaimMenu.CHOOSE_OWNER),
            () -> menu.isAdmin() && menu.view() == ClaimMenu.View.NEARBY, this::hasTrain);
        control("back", 8, FIRST_ACTION_Y, 57, METAL, () -> send(ClaimMenu.BACK),
            () -> menu.view() == ClaimMenu.View.RECIPIENTS, () -> true);
        control("assign_confirm", 216, FIRST_ACTION_Y, 84, AMBER, () -> send(ClaimMenu.ASSIGN),
            () -> menu.view() == ClaimMenu.View.RECIPIENTS, menu::hasRecipient);
        control("cancel", 52, 137, 55, METAL, () -> send(ClaimMenu.BACK), this::confirming, () -> true);
        control("confirm_release", 165, 137, 91, AMBER, () -> send(ClaimMenu.CONFIRM_RELEASE),
            () -> menu.view() == ClaimMenu.View.RELEASE, this::hasTrain);
        control("confirm_delete_short", 165, 137, 91, RED, () -> send(ClaimMenu.CONFIRM_DELETE),
            () -> menu.view() == ClaimMenu.View.DELETE, this::hasTrain);
        updateControls();
    }

    private MetalButton control(String key, int x, int y, int width, int color, Runnable action,
                                BooleanSupplier visible, BooleanSupplier active) {
        var button = addRenderableWidget(new MetalButton(leftPos + x, topPos + y, width,
            key.isEmpty() ? 17 : y < ACTION_AREA_TOP ? 17 : 19, key.isEmpty() ? Component.empty() : label(key), color, action));
        controls.add(new Control(button, visible, active));
        return button;
    }

    private boolean browsing() {
        return menu.view() == ClaimMenu.View.LIST || menu.view() == ClaimMenu.View.NEARBY;
    }

    private boolean confirming() {
        return menu.view() == ClaimMenu.View.RELEASE || menu.view() == ClaimMenu.View.DELETE;
    }

    private boolean claimedList() {
        return menu.view() == ClaimMenu.View.LIST;
    }

    private boolean hasTrain() {
        return !menu.detail().isEmpty();
    }

    private void submitSearch() {
        PacketDistributor.sendToServer(new ClaimSearchPayload(menu.containerId, search.getValue()));
    }

    private void send(int action) {
        if (minecraft != null && minecraft.gameMode != null) {
            minecraft.gameMode.handleInventoryButtonClick(menu.containerId, action);
        }
    }

    private void updateControls() {
        search.visible = browsing();
        if (!search.visible) search.setFocused(false);
        for (var control : controls) {
            control.button().visible = control.visible().getAsBoolean();
            control.button().active = control.active().getAsBoolean();
        }
        controls.get(1).button().color = menu.nearby() ? METAL : AMBER;
        controls.get(2).button().color = menu.nearby() ? AMBER : METAL;
        for (int row = 0; row < ClaimMenu.PAGE_SIZE; row++) {
            var button = controls.get(3 + row).button();
            ItemStack entry = menu.row(row);
            button.color = menu.selectedRow() == row ? BRONZE : WELL;
            button.setMessage(entry.getHoverName());
            if (!entry.isEmpty()) {
                var description = Component.empty().append(entry.getHoverName());
                for (Component line : lore(entry)) description.append("\n").append(line);
                button.describe(description);
            }
        }
    }

    @Override
    public boolean keyPressed(int key, int scanCode, int modifiers) {
        if (search.visible && search.isFocused()) {
            if (key == 257 || key == 335) {
                submitSearch();
                return true;
            }
            if (key != 256) {
                search.keyPressed(key, scanCode, modifiers);
                return true;
            }
        }
        if (key == 256 && (confirming() || menu.view() == ClaimMenu.View.RECIPIENTS)) {
            send(ClaimMenu.BACK);
            return true;
        }
        return super.keyPressed(key, scanCode, modifiers);
    }

    @Override
    public void render(@Nonnull GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        updateControls();
        super.render(g, mouseX, mouseY, partialTick);
    }

    @Override
    protected void renderBg(@Nonnull GuiGraphics g, float partialTick, int mouseX, int mouseY) {
        panel(g, leftPos, topPos, imageWidth, imageHeight, DARK, true);
        panel(g, leftPos, topPos, imageWidth, 22, METAL, false);
        panel(g, leftPos + 5, topPos + ACTION_AREA_TOP, imageWidth - 10, imageHeight - ACTION_AREA_TOP - 5,
            WELL, true);
        g.hLine(leftPos + 8, leftPos + imageWidth - 9, topPos + STATUS_Y - 4, 0xFF5D5B50);
        panel(g, leftPos + 5, topPos + 27, 133, 152, WELL, true);
        panel(g, leftPos + 142, topPos + 27, 161, 152, WELL, true);
        g.hLine(leftPos + 8, leftPos + 134, topPos + PAGE_BUTTON_Y - 2, 0xFF5D5B50);
        panel(g, leftPos + 146, topPos + 31, 153, 21, BRONZE, true);
        if (confirming()) {
            g.fill(leftPos, topPos, leftPos + imageWidth, topPos + imageHeight, 0xC0151515);
            metalWindow(g, leftPos + 46, topPos + 52, 216, 109,
                menu.view() == ClaimMenu.View.DELETE ? 0xFFD4A197 : METAL);
        }
    }

    @Override
    protected void renderLabels(@Nonnull GuiGraphics g, int mouseX, int mouseY) {
        if (confirming()) {
            boolean deleting = menu.view() == ClaimMenu.View.DELETE;
            text(g, font, label(deleting ? "delete_question" : "release_question"), 53, 59, 197, INK);
            text(g, font, menu.detail().getHoverName(), 53, 79, 197, AMBER);
            int y = 93;
            for (var line : font.split(label(deleting ? "delete_note" : "release_note"), 195)) {
                g.drawString(font, line, 53, y, TEXT, false);
                y += 10;
            }
            return;
        }
        var view = menu.view();
        text(g, font, view == ClaimMenu.View.RECIPIENTS ? label("choose_owner") : title, 8, 7, 290, INK);
        if (view == ClaimMenu.View.RECIPIENTS) {
            text(g, font, label("assign_conditions"), 9, 52, 124, MUTED);
        }
        if (menu.row(0).isEmpty()) text(g, font, label("empty"), 9, 78, 123, MUTED);
        var footer = menu.footer();
        if (claimedList() && footer.size() > 3) {
            text(g, font, footer.get(3), 9, STATUS_Y, 290, TEXT);
        }
        if (footer.size() >= 3) {
            var page = footer.get(1);
            int pageWidth = Math.min(font.width(page), 82);
            text(g, font, page, 71 - pageWidth / 2, PAGE_BUTTON_Y + 4, 82, MUTED);
            text(g, font, footer.get(0), 149, PAGE_BUTTON_Y + 4, 145, AMBER);
        }
        if (!hasTrain()) {
            text(g, font, label("select_train"), 151, 38, 143, AMBER);
            return;
        }
        ItemStack train = menu.detail();
        text(g, font, train.getHoverName(), 151, 38, 143, AMBER);
        text(g, font, label(menu.nearby() ? "available" : "claimed_status"), 149, 59, 145, GREEN);
        var lines = lore(train);
        for (int i = 0; i < lines.size(); i++) {
            int y = 73 + i * 15;
            if (i == 4) {
                text(g, font, label("uuid"), 149, y, 145, MUTED);
                g.pose().pushPose();
                g.pose().translate(149, y + 11, 0);
                g.pose().scale(0.73f, 0.73f, 1);
                text(g, font, lines.get(i), 0, 0, 198, TEXT);
                g.pose().popPose();
            } else {
                text(g, font, lines.get(i), 149, y, 145, TEXT);
            }
        }
        if (menu.nearby() && footer.size() >= 3) text(g, font, footer.get(2), 149, 156, 145, MUTED);
    }

    private static List<Component> lore(ItemStack stack) {
        return stack.getOrDefault(DataComponents.LORE, ItemLore.EMPTY).lines();
    }
}
