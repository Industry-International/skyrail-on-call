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
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemLore;
import net.neoforged.neoforge.network.PacketDistributor;

final class ClaimManagementScreen extends AbstractContainerScreen<ClaimMenu> {
    private static final int PAGE_BUTTON_Y = 159;
    private static final int ACTION_AREA_TOP = 181;
    private static final int ACTION_AREA_HEIGHT = 65;
    private static final int FIRST_ACTION_Y = ACTION_AREA_TOP + 5;
    private static final int SECOND_ACTION_Y = ACTION_AREA_TOP + 27;
    private static final int STATUS_DIVIDER_Y = ACTION_AREA_TOP + 50;
    private static final int STATUS_TEXT_X = 9;
    private static final int STATUS_TEXT_Y = STATUS_DIVIDER_Y + 5;
    private static final int JOURNEY_BUTTON_X = 216;
    private static final int ACTION_BUTTON_WIDTH = 83;
    private static final int NAVIGATION_BUTTON_WIDTH = 116;

    private record Control(MetalButton button, BooleanSupplier visible, BooleanSupplier active) {}
    private final List<Control> controls = new ArrayList<>();
    private final List<TrainRow> trainRows = new ArrayList<>();
    private EditBox search;
    private MetalButton listTab;
    private MetalButton nearbyTab;

    ClaimManagementScreen(ClaimMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        imageWidth = 308;
        imageHeight = ACTION_AREA_TOP + ACTION_AREA_HEIGHT + 5;
    }

    @Override
    protected void init() {
        String query = search == null ? menu.search() : search.getValue();
        super.init();
        controls.clear();
        trainRows.clear();
        search = addRenderableWidget(new EditBox(font, leftPos + 10, topPos + 51, 92, 15, label("search_input")));
        search.setMaxLength(ClaimSearchPayload.MAX_LENGTH);
        search.setValue(query);
        search.setHint(label("search_input"));
        control("search_submit", 104, 50, 31, METAL, this::submitSearch, this::browsing, () -> true);
        listTab = control(menu.isAdmin() ? "all_short" : "mine_short", 8, 31, 62, METAL,
            () -> send(ClaimMenu.LIST), this::browsing, () -> true);
        nearbyTab = control("nearby_short", 72, 31, 63, METAL, () -> send(ClaimMenu.NEARBY), this::browsing, () -> true);
        for (int index = 0; index < ClaimMenu.PAGE_SIZE; index++) {
            int row = index;
            trainRows.add(addRenderableWidget(new TrainRow(row)));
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
        control("delete", 8, SECOND_ACTION_Y, 116, RED, () -> send(ClaimMenu.DELETE),
            () -> menu.isAdmin() && menu.view() == ClaimMenu.View.NEARBY, this::hasTrain);
        control("remote_call", 129, SECOND_ACTION_Y, ACTION_BUTTON_WIDTH, AMBER, () -> send(ClaimMenu.REMOTE_CALL),
            menu::showsTrainControls, this::hasTrain);
        control("emergency_stop", 216, SECOND_ACTION_Y, ACTION_BUTTON_WIDTH, RED, () -> send(ClaimMenu.EMERGENCY_STOP),
            menu::showsTrainControls, this::hasTrain);
        control("navigation", 8, SECOND_ACTION_Y, NAVIGATION_BUTTON_WIDTH, AMBER, () -> send(ClaimMenu.NAVIGATION),
            () -> menu.isAdmin() ? claimedList() : browsing(), () -> true);
        var journey = control("view_journey", JOURNEY_BUTTON_X, STATUS_DIVIDER_Y + 2, ACTION_BUTTON_WIDTH,
            AMBER, () -> send(ClaimMenu.VIEW_JOURNEY), () -> claimedList() && menu.hasRemoteJourney(), () -> true);
        journey.setHeight(12);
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
            y < ACTION_AREA_TOP ? 17 : 19, label(key), color, action));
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
        listTab.color = menu.nearby() ? METAL : AMBER;
        nearbyTab.color = menu.nearby() ? AMBER : METAL;
        int count = (int) trainRows.stream().filter(button -> !menu.row(button.row).isEmpty()).count();
        for (var button : trainRows) {
            int row = button.row;
            ItemStack entry = menu.row(row);
            button.visible = !confirming() && !entry.isEmpty();
            int rowHeight = count <= 3 ? 25 : 16;
            button.setHeight(rowHeight);
            button.setY(topPos + 68 + row * (rowHeight + 2));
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
        panel(g, leftPos + 5, topPos + ACTION_AREA_TOP, imageWidth - 10, ACTION_AREA_HEIGHT,
            WELL, true);
        g.hLine(leftPos + 8, leftPos + imageWidth - 9, topPos + STATUS_DIVIDER_Y, 0xFF5D5B50);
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
        text(g, font, view == ClaimMenu.View.RECIPIENTS ? label("choose_owner") : title, 8, 7, 264, INK);
        text(g, font, Component.translatable("key.keyboard.escape"), 279, 7, 21, INK);
        if (view == ClaimMenu.View.RECIPIENTS) {
            text(g, font, label("assign_conditions"), 9, 52, 124, MUTED);
        }
        if (menu.row(0).isEmpty()) text(g, font, label("empty"), 9, 78, 123, MUTED);
        var footer = menu.footer();
        if (menu.showsTrainControls() && footer.size() > 3) {
            int statusRight = menu.hasRemoteJourney() ? JOURNEY_BUTTON_X - 4 : imageWidth - 9;
            text(g, font, footer.get(3), STATUS_TEXT_X, STATUS_TEXT_Y, statusRight - STATUS_TEXT_X, TEXT);
        }
        if (footer.size() >= 3) {
            var page = footer.get(1);
            int pageWidth = Math.min(font.width(page), 82);
            text(g, font, page, 71 - pageWidth / 2, PAGE_BUTTON_Y + 4, 82, MUTED);
            text(g, font, footer.getFirst(), 149, PAGE_BUTTON_Y + 4, 145, AMBER);
        }
        if (!hasTrain()) {
            text(g, font, label("select_train"), 151, 38, 143, AMBER);
            return;
        }
        ItemStack train = menu.detail();
        text(g, font, train.getHoverName(), 151, 38, 143, AMBER);
        text(g, font, label(menu.nearby() ? "available" : "claimed_status"), 149, 59, 145, GREEN);
        var lines = lore(train);
        if (lines.size() < 5) return;
        text(g, font, label("detail_heading"), 149, 72, 145, TEXT);
        g.hLine(149, 294, 82, 0xFF676660);
        detailValue(g, "detail_owner", argument(lines.get(0), "owner", 0), 87);
        Component dimension = argument(lines.get(1), "location", 0);
        Component position = argument(lines.get(1), "location", 1);
        detailValue(g, "detail_dimension", dimension, 99);
        detailValue(g, "detail_position", position == null ? lines.get(1) : position, 111);
        detailValue(g, "detail_carriages", argument(lines.get(2), "carriages", 0), 123);
        detailValue(g, "detail_passengers", lines.get(3), 135);
        g.hLine(149, 294, 146, 0xFF676660);
        text(g, font, label("uuid"), 149, 151, 26, MUTED);
        smallText(g, lines.get(4), 177, 151, 118, TEXT, 0.72f);
        if (menu.nearby() && footer.size() >= 3) {
            smallText(g, footer.get(2), 220, PAGE_BUTTON_Y + 5, 75, MUTED, 0.8f);
        }
    }

    private void detailValue(GuiGraphics g, String key, Component value, int y) {
        text(g, font, label(key), 149, y, 47, MUTED);
        text(g, font, value == null ? Component.literal("—") : value, 199, y, 96, TEXT);
    }

    private static Component argument(Component line, String key, int index) {
        if (!(line.getContents() instanceof TranslatableContents content)
            || !content.getKey().equals("skyrail_on_call.claim." + key) || content.getArgs().length <= index) return null;
        Object value = content.getArgs()[index];
        return value instanceof Component component ? component : Component.literal(String.valueOf(value));
    }

    private void smallText(GuiGraphics g, Component value, int x, int y, int width, int color, float scale) {
        g.pose().pushPose();
        g.pose().translate(x, y, 0);
        g.pose().scale(scale, scale, 1);
        text(g, font, value, 0, 0, (int) (width / scale), color);
        g.pose().popPose();
    }

    private final class TrainRow extends MetalButton {
        private final int row;

        private TrainRow(int row) {
            super(leftPos + 8, topPos + 68, 127, 25, Component.empty(), WELL, () -> send(row));
            this.row = row;
        }

        @Override
        protected void renderWidget(@Nonnull GuiGraphics g, int mouseX, int mouseY, float partialTick) {
            int x = getX();
            int y = getY();
            boolean selected = menu.selectedRow() == row;
            panel(g, x, y, width, height, selected ? 0xFF624C32 : 0xFF3D3D3B, true);
            if (selected) g.fill(x + 2, y + 2, x + 4, y + height - 2, AMBER);
            if (isHoveredOrFocused()) g.renderOutline(x, y, width, height, 0xFFF9D98B);
            var lines = lore(menu.row(row));
            boolean showLocation = menu.view() != ClaimMenu.View.RECIPIENTS && lines.size() >= 2;
            if (!showLocation) {
                text(g, font, getMessage(), x + 7, y + (height - 8) / 2, width - 13, TEXT);
                return;
            }
            int nameWidth = width - 13;
            if (menu.isAdmin() && !menu.nearby()) {
                var owner = argument(lines.getFirst(), "owner", 0);
                if (owner != null) {
                    nameWidth -= 31;
                    smallText(g, owner, x + width - 33, y + 2, 27, MUTED, 0.75f);
                }
            }
            float scale = height >= 25 ? 1 : 0.82f;
            smallText(g, getMessage(), x + 7, y + (height >= 25 ? 4 : 2), nameWidth, TEXT, scale);
            var dimension = argument(lines.get(1), "location", 0);
            var position = argument(lines.get(1), "location", 1);
            Component location = dimension == null || position == null ? lines.get(1)
                : Component.empty().append(dimension).append(" · ").append(position);
            smallText(g, location, x + 7, y + (height >= 25 ? 15 : 9), width - 13, MUTED, 0.72f);
        }
    }

    private static List<Component> lore(ItemStack stack) {
        return stack.getOrDefault(DataComponents.LORE, ItemLore.EMPTY).lines();
    }
}
