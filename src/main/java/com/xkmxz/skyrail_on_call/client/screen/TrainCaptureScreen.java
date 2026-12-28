package com.xkmxz.skyrail_on_call.client.screen;

import static com.xkmxz.skyrail_on_call.client.screen.ClaimGui.*;

import com.xkmxz.skyrail_on_call.server.menu.TrainCaptureMenu;
import com.xkmxz.skyrail_on_call.server.menu.TrainCapturePayload;
import com.xkmxz.skyrail_on_call.server.train.capture.TrainCapture;
import com.xkmxz.skyrail_on_call.train.template.StylePackDraft;
import javax.annotation.Nonnull;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;

final class TrainCaptureScreen extends AbstractContainerScreen<TrainCaptureMenu> {
    private static final int ROWS = 5;
    private int page;
    private int destination;
    private boolean choosingAgain;
    private EditBox idField;
    private String id = "";

    TrainCaptureScreen(TrainCaptureMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        imageWidth = 280;
        imageHeight = 205;
    }

    @Override
    protected void init() {
        super.init();
        idField = null;
        boolean choosing = menu.selected() < 0 || choosingAgain;
        int total = choosing ? menu.options().size() : menu.results().size();
        int pages = Math.max(1, (total + ROWS - 1) / ROWS);
        for (int i = page * ROWS; i < Math.min(total, (page + 1) * ROWS); i++) {
            if (!choosing) break;
            int index = i;
            var title = menu.options().get(i);
            button(10, 50 + (i % ROWS) * 16, 260, title,
                () -> send(index, "", "")).setTooltip(Tooltip.create(title));
        }
        if (pages > 1) {
            button(10, 133, 20, Component.literal("‹"), () -> page(page - 1)).active = page > 0;
            button(34, 133, 20, Component.literal("›"), () -> page(page + 1)).active = page + 1 < pages;
        }
        button(10, 181, 55, label("close"), this::onClose);
        if (!choosing && menu.options().size() > 1) button(69, 181, 58, label("choose"), () -> {
            choosingAgain = true;
            page(0);
        });
        if (!choosing && menu.ready()) {
            boolean single = menu.count() == 1;
            Component fieldLabel = label(single ? "schematic_name" : "id");
            var packs = java.util.List.copyOf(menu.destinations().keySet());
            String pack = single || destination == 0 ? "" : packs.get(destination - 1);
            if (!single) {
                Component target = pack.isEmpty() ? label("temporary_pack")
                    : TrainCapture.label("append_pack", menu.destinations().get(pack));
                var selector = button(10, 155, 260, target, () -> {
                    destination = (destination + 1) % (packs.size() + 1);
                    rebuildWidgets();
                });
                selector.active = !packs.isEmpty();
                selector.setTooltip(Tooltip.create(target));
            }
            idField = new EditBox(font, leftPos + (single ? 10 : 131), topPos + (single ? 155 : 181),
                single ? 260 : 79, 16, fieldLabel);
            idField.setMaxLength(64);
            idField.setSuggestion(id.isEmpty() ? fieldLabel.getString() : null);
            idField.setValue(id);
            addRenderableWidget(idField);
            var save = button(215, 181, 55, label("save"), () -> send(-1, id, pack));
            save.color = AMBER;
            save.active = !id.isBlank();
            idField.setResponder(value -> {
                id = value;
                idField.setSuggestion(value.isEmpty() ? fieldLabel.getString() : null);
                save.active = !value.isBlank();
            });
        }
    }

    private void page(int next) {
        page = next;
        rebuildWidgets();
    }

    private void send(int selected, String id, String pack) {
        PacketDistributor.sendToServer(new TrainCapturePayload(menu.containerId, selected, id, pack));
    }

    private MetalButton button(int x, int y, int width, Component caption, Runnable action) {
        return addRenderableWidget(new MetalButton(leftPos + x, topPos + y, width, 15, caption, BRONZE, action));
    }

    @Override
    protected void renderBg(@Nonnull GuiGraphics graphics, float delta, int mouseX, int mouseY) {
        panel(graphics, leftPos, topPos, imageWidth, imageHeight, DARK, true);
        panel(graphics, leftPos, topPos, imageWidth, 23, METAL, false);
        panel(graphics, leftPos + 6, topPos + 27, 268, 123, WELL, true);
        text(graphics, font, title, leftPos + 10, topPos + 8, 260, INK);
        if (menu.selected() < 0 || choosingAgain) {
            text(graphics, font, label("choose_hint"), leftPos + 10, topPos + 34, 260, AMBER);
            return;
        }
        text(graphics, font, menu.options().get(menu.selected()), leftPos + 10, topPos + 34, 260, AMBER);
        if (menu.results().isEmpty()) {
            text(graphics, font, TrainCapture.label("carriage_limit", StylePackDraft.MAX_CARRIAGES),
                leftPos + 10, topPos + 53, 260, TEXT);
        }
        for (int i = page * ROWS; i < Math.min(menu.results().size(), (page + 1) * ROWS); i++) {
            String role = menu.count() == 1 ? "single_car" : i == 0 ? "head" : i == menu.count() - 1 ? "tail" : "middle";
            var line = TrainCapture.label("row", i + 1, label(role), menu.results().get(i));
            int y = topPos + 53 + (i % ROWS) * 15;
            text(graphics, font, line, leftPos + 10, y, 260, TEXT);
        }
    }

    @Override
    public void render(@Nonnull GuiGraphics graphics, int mouseX, int mouseY, float delta) {
        super.render(graphics, mouseX, mouseY, delta);
        if (menu.selected() < 0 || choosingAgain || mouseX < leftPos + 10 || mouseX >= leftPos + 270) return;
        int y = mouseY - topPos - 53;
        int index = page * ROWS + y / 15;
        if (y >= 0 && y < ROWS * 15 && index < menu.results().size()) {
            graphics.renderTooltip(font, menu.results().get(index), mouseX, mouseY);
        }
    }

    @Override
    protected void renderLabels(@Nonnull GuiGraphics graphics, int mouseX, int mouseY) {}

    @Override
    public boolean keyPressed(int key, int scanCode, int modifiers) {
        if (idField != null && idField.isFocused() && key != GLFW.GLFW_KEY_ESCAPE) {
            idField.keyPressed(key, scanCode, modifiers);
            return true;
        }
        return super.keyPressed(key, scanCode, modifiers);
    }

    private static Component label(String key) {
        return TrainCapture.label(key);
    }
}
