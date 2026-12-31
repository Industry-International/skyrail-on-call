package com.xkmxz.skyrail_on_call.client.screen;

import static com.xkmxz.skyrail_on_call.server.menu.TrainEditorMenu.*;

import com.xkmxz.skyrail_on_call.client.TrainCollectorOutline;
import com.xkmxz.skyrail_on_call.server.menu.TrainEditorMenu;
import com.xkmxz.skyrail_on_call.server.menu.TrainEditorPayload;
import java.util.UUID;
import javax.annotation.Nonnull;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Inventory;
import net.neoforged.neoforge.network.PacketDistributor;

final class TrainEditorScreen extends AbstractContainerScreen<TrainEditorMenu> {
    private static final int WIDTH = 340, HEIGHT = 233;
    private static final int STEEL = 0xFFBAB9B0, INK = 0xFF171511, GOLD = 0xFFE6BC6B;
    private static final int PAPER = 0xFFF2E9D7, MUTED = 0xFFC0B6A0, WELL = 0xFF282620;
    private static final int GREEN = 0xFFB1D18D, RED = 0xFFFFA397;
    private UUID selected;
    private boolean details;
    private boolean editing;
    private boolean waiting;
    private int reply;
    private int scroll;
    private float scale;
    private float originX, originY;
    private int mouseX, mouseY;
    private Component tooltip;
    private CompoundTag snapshot;
    private boolean reviewExpanded;
    private boolean chooseRequired;
    private boolean opening = true;

    TrainEditorScreen(TrainEditorMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
    }

    @Override
    protected void init() {
        super.init();
        scale = Math.min(2f, Math.min((width - 12f) / WIDTH, (height - 12f) / HEIGHT));
        originX = (width - WIDTH * scale) / 2;
        originY = (height - HEIGHT * scale) / 2;
    }

    @Override
    protected void containerTick() {
        super.containerTick();
        if (waiting && reply != menu.replies()) waiting = false;
        updateView();
    }

    private ListTag candidates() {
        return menu.snapshot().getList("Candidates", Tag.TAG_COMPOUND);
    }

    private CompoundTag selectedTrain() {
        for (Tag entry : candidates()) {
            var train = (CompoundTag) entry;
            if (train.getUUID("Id").equals(selected)) return train;
        }
        return null;
    }

    private void updateView() {
        var next = menu.snapshot();
        if (next == snapshot) return;
        snapshot = next;
        boolean active = next.getBoolean("Editing");
        if (active != editing) {
            scroll = 0;
            editing = active;
            details = false;
            chooseRequired = false;
            reviewExpanded = false;
            TrainCollectorOutline.clearEditorHighlight();
        }
        var trains = candidates();
        if (active || selected != null && selectedTrain() == null) {
            if (!active) chooseRequired = true;
            selected = null;
            details = false;
            TrainCollectorOutline.clearEditorHighlight();
        }
        var train = selectedTrain();
        if (train != null && train.contains("Reason") && TrainCollectorOutline.editorHighlighted(selected)) {
            TrainCollectorOutline.clearEditorHighlight();
        }
        if (opening && next.getBoolean("Ready")) TrainCollectorOutline.clearEditorHighlight();
        if (trains.size() > 1 && selected == null) chooseRequired = true;
        if (!active && !chooseRequired && selected == null && trains.size() == 1) {
            selected = trains.getCompound(0).getUUID("Id");
        }
        var cars = next.getList("Carriages", Tag.TAG_COMPOUND);
        if (active && (next.contains("PendingCarriage") || next.getInt("BlockedCarriage") > 0)) {
            int focus = next.getInt("BlockedCarriage") > 0
                ? next.getInt("BlockedCarriage") - 1 : next.getInt("PendingCarriage");
            if (focus < scroll || focus >= scroll + 4) scroll = Mth.clamp(focus - 2, 0, Math.max(0, cars.size() - 4));
        }
    }

    private boolean picking() {
        return !editing && !details && !candidates().isEmpty() && (chooseRequired || candidates().size() > 1);
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float partialTick) {
        updateView();
        g.fill(0, 0, width, height, 0x9924221E);
        mouseX = Mth.floor((mx - originX) / scale);
        mouseY = Mth.floor((my - originY) / scale);
        tooltip = null;
        g.pose().pushPose();
        g.pose().translate(originX, originY, 0);
        g.pose().scale(scale, scale, 1);
        box(g, 0, 0, WIDTH, HEIGHT, INK);
        box(g, 1, 1, WIDTH - 2, HEIGHT - 2, STEEL);
        box(g, 1, 1, WIDTH - 2, 1, 0xFFE8E3D5);
        ClaimGui.panel(g, 6, 6, 328, 20, 0xFFD0A25D, false);
        draw(g, title, 13, 12, 277, INK);
        draw(g, Component.literal("Esc"), 308, 12, 24, INK);
        box(g, 6, 200, 328, 1, 0xFF817C70);
        button(g, "close", 6, 206, 39, true, false);
        if (picking()) renderPicker(g);
        else renderDetails(g);
        g.pose().popPose();
        if (tooltip != null) g.renderTooltip(font, font.split(tooltip, Math.max(80, width / 2)), mx, my);
        if (menu.snapshot().getBoolean("Ready")) opening = false;
    }

    private void renderPicker(GuiGraphics g) {
        var trains = candidates();
        var train = selectedTrain();
        int enabled = 0;
        for (Tag entry : trains) if (!((CompoundTag) entry).contains("Reason")) enabled++;
        box(g, 6, 29, 328, 24, 0xFF493521);
        draw(g, label("choose"), 13, 37, 208, PAPER);
        draw(g, label("nearby", trains.size(), enabled), 228, 37, 100, MUTED);
        ClaimGui.panel(g, 6, 57, 194, 139, WELL, true);
        var state = menu.snapshot();
        if (state.getBoolean("Failed")) {
            var error = read(state, "Feedback");
            draw(g, error, 12, 63, 180, RED);
            if (inside(12, 60, 180, 14)) tooltip = error;
        } else {
            draw(g, label("summoned"), 12, 63, 180, GOLD);
        }
        scroll = Mth.clamp(scroll, 0, Math.max(0, trains.size() - 4));
        for (int i = 0; i < 4 && scroll + i < trains.size(); i++) {
            var entry = trains.getCompound(scroll + i);
            int y = 74 + i * 29;
            boolean disabled = entry.contains("Reason");
            boolean chosen = entry.getUUID("Id").equals(selected);
            box(g, 12, y, 181, 26, disabled ? 0xFF302F2B : chosen ? 0xFF463725 : 0xFF373329);
            if (chosen) box(g, 12, y, 2, 26, GOLD);
            g.renderOutline(18, y + 6, 7, 7, disabled ? 0xFF59554A : chosen ? GOLD : MUTED);
            if (chosen && !disabled) box(g, 20, y + 8, 3, 3, GOLD);
            draw(g, read(entry, "Name"), 30, y + 3, 78, disabled ? MUTED : PAPER);
            Component reason = disabled ? read(entry, "Reason") : label(chosen ? "selected" : "available");
            draw(g, reason, 111, y + 3, 80, disabled ? MUTED : chosen ? GOLD : GREEN);
            draw(g, trainPosition(entry), 30, y + 15, 159, MUTED);
            if (disabled && inside(12, y, 181, 26)) tooltip = reason;
        }
        scrollBar(g, 194, 74, 114, trains.size());
        renderHighlight(g, train);
        button(g, "continue", 248, 206, 86, !waiting && train != null && !train.contains("Reason"), true);
    }

    private void renderHighlight(GuiGraphics g, CompoundTag train) {
        boolean highlighted = train != null && TrainCollectorOutline.editorHighlighted(selected);
        ClaimGui.panel(g, 204, 57, 130, 139, WELL, true);
        draw(g, label("highlight"), 210, 63, 76, GOLD);
        draw(g, label(highlighted ? "on" : "off"), 294, 63, 36, highlighted ? GOLD : MUTED);
        box(g, 210, 74, 118, 65, 0xFF201E19);
        draw(g, label("diagram"), 215, 77, 107, MUTED);
        for (int rail = 0; rail < 3; rail++) {
            int y = 91 + rail * 16;
            box(g, 214, y, 110, 1, 0xFF514C41);
            box(g, 214, y + 4, 110, 1, 0xFF514C41);
            for (int x = 215; x < 324; x += 6) box(g, x, y - 1, 1, 7, 0xFF514C41);
            if (rail < 2) {
                int count = Mth.clamp(rail == 0 && train != null ? train.getInt("Carriages") : 4, 1, 8);
                int x = 269 - count * 6;
                if (rail == 0 && highlighted) g.renderOutline(x - 2, y - 4, count * 12 + 3, 12, GOLD);
                for (int car = 0; car < count; car++) {
                    box(g, x + car * 12, y - 2, 10, 8, rail == 0 && highlighted ? 0xFF9E763E : 0xFF696255);
                }
            }
        }
        if (train != null) {
            draw(g, read(train, "Name"), 210, 143, 118, PAPER);
            draw(g, trainPosition(train), 210, 155, 118, MUTED);
            draw(g, label("highlight_hint"), 210, 168, 118, PAPER);
            button(g, highlighted ? "hide_highlight" : "show_highlight", 258, 180, 70, !train.contains("Reason"), false);
        } else {
            draw(g, label("choose_hint"), 210, 145, 118, PAPER);
        }
    }

    private void renderDetails(GuiGraphics g) {
        var state = menu.snapshot();
        var train = selectedTrain();
        var cars = state.getList("Carriages", Tag.TAG_COMPOUND);
        int total = editing ? cars.size() : train == null ? 0 : train.getInt("Carriages");
        boolean pending = state.contains("PendingCarriage");
        boolean allowed = editing ? state.getBoolean("Allowed") : train != null && !train.contains("Reason");
        boolean failed = state.getBoolean("Failed");
        int tone = failed || !allowed ? RED : pending ? GOLD : GREEN;
        box(g, 6, 29, 328, 32, 0xFF493521);
        draw(g, editing ? read(state, "Name") : train == null ? title : read(train, "Name"), 13, 34, 242, PAPER);
        draw(g, label(editing ? "lifted_count" : "carriage_count", total), 13, 47, 242, MUTED);
        box(g, 267, 37, 57, 16, WELL);
        draw(g, label(failed ? "blocked" : pending ? "pending_short" : editing ? "editing"
            : allowed ? "available" : "waiting_train"), 271, 41, 51, tone);
        ClaimGui.panel(g, 6, 65, 328, 88, WELL, true);
        draw(g, label("consist"), 14, 70, 155, GOLD);
        scroll = Mth.clamp(scroll, 0, Math.max(0, total - 4));
        if (total > 0) draw(g, label("range", scroll + 1, Math.min(scroll + 4, total), total), 272, 70, 56, MUTED);
        for (int i = 0; i < 4 && scroll + i < total; i++) {
            int car = scroll + i, y = 83 + i * 15;
            boolean blocked = state.getInt("BlockedCarriage") == car + 1;
            boolean target = pending && state.getInt("PendingCarriage") == car;
            int added = editing ? cars.getCompound(car).getInt("Added") : 0;
            box(g, 14, y, 304, 13, blocked ? 0xFF49302B : target ? 0xFF433626 : 0xFF343129);
            draw(g, Component.literal(String.format(java.util.Locale.ROOT, "%02d", car + 1)), 18, y + 2, 18, GOLD);
            draw(g, label(car == 0 ? "head" : car == total - 1 ? "tail" : "middle"), 38, y + 2, 140, PAPER);
            if (blocked || target || added > 0) {
                draw(g, blocked ? label("blocked") : target ? label("blocks_pending", state.getInt("PendingCount"))
                    : label("blocks_added", added), 225, y + 2, 91, blocked ? RED : target ? GOLD : GREEN);
            }
        }
        scrollBar(g, 322, 83, 59, total);
        ClaimGui.panel(g, 6, 157, 328, 39, failed ? 0xFF422A25 : 0xFF302D25, true);
        box(g, 8, 159, 2, 35, tone);
        Component feedback = feedback(state, train, allowed, pending);
        Component heading = label(waiting || !state.getBoolean("Ready") ? "checking" : failed ? "blocked"
            : state.contains("Feedback") ? "result" : pending ? "confirm"
            : editing ? "editing" : allowed ? "disassemble" : "waiting_train");
        draw(g, heading, 14, 161, 312, tone);
        var lines = font.split(feedback, 312);
        for (int i = 0; i < Math.min(lines.size(), 2); i++) {
            g.drawString(font, lines.get(i), 14, 173 + i * 10, PAPER, false);
        }
        if (lines.size() > 2 && (reviewExpanded || inside(6, 157, 328, 39))) tooltip = feedback;
        if (!editing && !candidates().isEmpty() && (chooseRequired || candidates().size() > 1)) button(g, "back", 50, 206, 55, !waiting, false);
        if (pending) button(g, "clear", 125, 206, 57, allowed && !waiting, false);
        if (state.contains("Blocked")) button(g, "locate", 187, 206, 57, true, false);
        else if (!editing && !allowed) button(g, "refresh", 187, 206, 57, !waiting, false);
        boolean retry = failed && editing && !pending;
        button(g, pending ? "confirm" : editing ? retry ? "retry" : "reassemble" : "disassemble",
            248, 206, 86, allowed && !waiting, true);
    }

    private Component feedback(CompoundTag state, CompoundTag train, boolean allowed, boolean pending) {
        if (waiting || !state.getBoolean("Ready")) return label("checking_hint");
        if (state.contains("Feedback")) return read(state, "Feedback");
        if (!allowed) {
            if (editing) return Component.translatable("skyrail_on_call.train_editor.permission");
            return train != null ? read(train, "Reason") : Component.translatable("skyrail_on_call.train_editor.no_train");
        }
        if (pending) return label("pending_detail", state.getInt("PendingCarriage") + 1, state.getInt("PendingCount"));
        return label(editing ? "reassemble_hint" : "disassemble_hint");
    }

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        if (button != 0) return false;
        mouseX = Mth.floor((x - originX) / scale);
        mouseY = Mth.floor((y - originY) / scale);
        if (inside(6, 206, 39, 19)) {
            onClose();
            return true;
        }
        var state = menu.snapshot();
        var train = selectedTrain();
        if (picking()) {
            int row = (mouseY - 74) / 29;
            if (inside(12, 74, 181, 116) && row + scroll < candidates().size()
                && (mouseY - 74) % 29 < 26) {
                var chosen = candidates().getCompound(row + scroll);
                if (!chosen.contains("Reason")) {
                    selected = chosen.getUUID("Id");
                    TrainCollectorOutline.highlightEditorTrain(selected);
                }
            } else if (train != null && !train.contains("Reason")) {
                if (inside(258, 180, 70, 19)) {
                    if (TrainCollectorOutline.editorHighlighted(selected)) TrainCollectorOutline.clearEditorHighlight();
                    else TrainCollectorOutline.highlightEditorTrain(selected);
                } else if (!waiting && inside(248, 206, 86, 19)) {
                    details = true;
                    if (state.getBoolean("Failed")) send(REFRESH);
                    scroll = 0;
                }
            }
            return true;
        }
        if (inside(6, 157, 328, 39)) {
            reviewExpanded = !reviewExpanded;
            return true;
        }
        if (state.contains("Blocked") && inside(187, 206, 57, 19)) {
            TrainCollectorOutline.highlightEditorBlock(BlockPos.of(state.getLong("Blocked")));
            onClose();
            return true;
        }
        if (waiting || !state.getBoolean("Ready")) return true;
        boolean allowed = editing ? state.getBoolean("Allowed") : train != null && !train.contains("Reason");
        boolean pending = state.contains("PendingCarriage");
        if (!editing && !candidates().isEmpty() && (chooseRequired || candidates().size() > 1) && inside(50, 206, 55, 19)) {
            details = false;
            chooseRequired = true;
            scroll = 0;
        } else if (!editing && !allowed && !state.contains("Blocked") && inside(187, 206, 57, 19)) {
            send(REFRESH);
        } else if (allowed && pending && inside(125, 206, 57, 19)) {
            send(CLEAR);
        } else if (allowed && inside(248, 206, 86, 19)) {
            send(pending ? CONFIRM : editing ? REASSEMBLE : DISASSEMBLE);
        }
        return true;
    }

    @Override
    public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        int total;
        if (picking()) total = candidates().size();
        else if (editing) total = menu.snapshot().getList("Carriages", Tag.TAG_COMPOUND).size();
        else {
            var train = selectedTrain();
            total = train == null ? 0 : train.getInt("Carriages");
        }
        if (vertical != 0) scroll = Mth.clamp(scroll + (vertical < 0 ? 1 : -1), 0, Math.max(0, total - 4));
        return true;
    }

    private void send(int action) {
        var data = menu.snapshot();
        waiting = true;
        reply = menu.replies();
        reviewExpanded = false;
        PacketDistributor.sendToServer(new TrainEditorPayload.Action(menu.containerId, action, editing,
            TrainEditorMenu.sessionId(data), selected, data.getInt("PendingCarriage"), data.getInt("PendingCount"),
            data.getLong("First"), data.getLong("Second")));
    }

    private Component read(CompoundTag data, String key) {
        if (!data.contains(key) || minecraft == null || minecraft.level == null) return Component.empty();
        try {
            var component = Component.Serializer.fromJson(data.getString(key), minecraft.level.registryAccess());
            return component == null ? Component.empty() : component;
        } catch (com.google.gson.JsonParseException failure) {
            return Component.empty();
        }
    }

    private Component trainPosition(CompoundTag train) {
        return label("position", train.getInt("Carriages"), BlockPos.of(train.getLong("Position")).toShortString());
    }

    private void button(GuiGraphics g, String name, int x, int y, int w, boolean enabled, boolean primary) {
        int fill = !enabled ? 0xFF77766F : primary ? 0xFFC49650 : 0xFFA3A29A;
        if (enabled && inside(x, y, w, 19)) fill = primary ? GOLD : STEEL;
        ClaimGui.panel(g, x, y, w, 19, fill, !enabled);
        var text = label(name);
        draw(g, text, x + (w - Math.min(w - 6, font.width(text))) / 2, y + 5, w - 6, INK);
    }

    private void scrollBar(GuiGraphics g, int x, int y, int h, int count) {
        if (count <= 4) return;
        int size = Math.max(5, h * 4 / count);
        box(g, x, y, 3, h, INK);
        box(g, x, y + (h - size) * scroll / (count - 4), 3, size, 0xFF94836A);
    }

    private boolean inside(int x, int y, int w, int h) {
        return mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + h;
    }

    private void draw(GuiGraphics g, Component text, int x, int y, int width, int color) {
        ClaimGui.text(g, font, text, x, y, width, color);
    }

    private static void box(GuiGraphics g, int x, int y, int w, int h, int color) {
        g.fill(x, y, x + w, y + h, color);
    }

    private static Component label(String key, Object... args) {
        return Component.translatable("skyrail_on_call.train_editor.gui." + key, args);
    }

    @Override
    protected void renderBg(@Nonnull GuiGraphics g, float partialTick, int mouseX, int mouseY) {}
}

