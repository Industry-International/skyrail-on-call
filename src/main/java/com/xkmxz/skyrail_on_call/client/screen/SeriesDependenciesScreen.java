package com.xkmxz.skyrail_on_call.client.screen;

import com.xkmxz.skyrail_on_call.train.template.TrainTemplates;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.ConfirmLinkScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import static com.xkmxz.skyrail_on_call.client.screen.ConfigLabels.label;

final class SeriesDependenciesScreen extends Screen {
    private record Row(Component name, Component detail, int color, URI link) {}
    private final Screen parent;
    private final List<Row> rows = new ArrayList<>();
    private final Component status;
    private int page;

    SeriesDependenciesScreen(Screen parent, String id) {
        super(label("dependencies_title", TrainTemplates.groupLabel(id, null)));
        this.parent = parent;
        var mods = TrainTemplates.requiredMods(id);
        long installed = mods.stream().filter(mod -> mod.installed()).count();
        for (var mod : mods) {
            boolean present = mod.installed();
            rows.add(new Row(Component.literal((present ? "✓  " : "×  ") + mod.name()),
                label(present ? "dependency_installed" : "dependency_missing", mod.id()),
                present ? 0xFF9ADB9C : 0xFFFF918C, mod.download()));
        }
        var blocks = TrainTemplates.missingSeriesBlocks().getOrDefault(id, List.of());
        for (var block : blocks) {
            rows.add(new Row(label("dependency_block", block),
                mods.stream().anyMatch(mod -> mod.id().equals(block.getNamespace()))
                    ? Component.literal(block.getNamespace()) : label("dependency_inferred", block.getNamespace()),
                0xFFFF918C, null));
        }
        status = label(blocks.isEmpty() && installed == mods.size() ? "dependencies_ready" : "dependencies_unavailable",
            installed, mods.size());
    }

    private int visibleRows() { return Math.max(1, Math.min(6, (height - 90) / 32)); }
    private int panelWidth() { return Math.min(355, width - 16); }
    private int left() { return (width - panelWidth()) / 2; }
    private int top() { return Math.max(4, (height - 86 - visibleRows() * 32) / 2); }

    @Override
    protected void init() {
        int footer = top() + 44 + visibleRows() * 32;
        int right = left() + panelWidth();
        for (int i = 0; i < visibleRows() && page + i < rows.size(); i++) {
            var row = rows.get(page + i);
            if (row.link() != null) {
                addRenderableWidget(Button.builder(label("dependency_download"), button -> {
                    URI uri = row.link();
                    minecraft.setScreen(new ConfirmLinkScreen(open -> {
                        if (open) Util.getPlatform().openUri(uri);
                        minecraft.setScreen(this);
                    }, uri.toString(), false));
                }).bounds(right - 71, top() + 46 + i * 32, 61, 20)
                    .tooltip(Tooltip.create(Component.literal(row.link().toString()))).build());
            }
        }
        addRenderableWidget(Button.builder(Component.literal("‹"), b -> changePage(-1))
            .bounds(left() + 10, footer, 22, 20).build()).active = page > 0;
        addRenderableWidget(Button.builder(Component.literal("›"), b -> changePage(1))
            .bounds(left() + 35, footer, 22, 20).build()).active = page + visibleRows() < rows.size();
        addRenderableWidget(Button.builder(Component.translatable("gui.back"), b -> onClose())
            .bounds(right - 71, footer, 61, 20).build());
    }

    private void changePage(int direction) {
        page = Math.max(0, page + direction * visibleRows());
        rebuildWidgets();
    }

    @Override
    public void onClose() { minecraft.setScreen(parent); }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics, mouseX, mouseY, partialTick);
        int x = left(), y = top(), w = panelWidth();
        graphics.fill(x, y, x + w, y + 74 + visibleRows() * 32, 0xFF2A221C);
        graphics.drawString(font, font.plainSubstrByWidth(title.getString(), w - 20), x + 10, y + 9, 0xFFF0B96C, false);
        graphics.drawString(font, font.plainSubstrByWidth(status.getString(), w - 20), x + 10, y + 25, 0xFFF7E7D4, false);
        for (int i = 0; i < visibleRows() && page + i < rows.size(); i++) {
            var row = rows.get(page + i);
            int rowTop = y + 42 + i * 32;
            graphics.fill(x + 8, rowTop, x + w - 8, rowTop + 28,
                row.color() == 0xFFFF918C ? 0xFF412725 : 0xFF332920);
            int textWidth = w - (row.link() == null ? 28 : 90);
            graphics.drawString(font, font.plainSubstrByWidth(row.name().getString(), textWidth), x + 14, rowTop + 4, row.color(), false);
            graphics.drawString(font, font.plainSubstrByWidth(row.detail().getString(), textWidth), x + 14, rowTop + 15, 0xFFC4AE98, false);
            if (mouseX >= x + 8 && mouseX < x + 14 + textWidth && mouseY >= rowTop && mouseY < rowTop + 28) {
                graphics.renderTooltip(font, List.of(row.name().getVisualOrderText(), row.detail().getVisualOrderText()), mouseX, mouseY);
            }
        }
        super.render(graphics, mouseX, mouseY, partialTick);
    }
}
