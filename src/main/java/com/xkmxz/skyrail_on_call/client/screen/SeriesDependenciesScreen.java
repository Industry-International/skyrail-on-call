package com.xkmxz.skyrail_on_call.client.screen;

import com.xkmxz.skyrail_on_call.server.train.network.GenerationPayload.Entry;
import com.xkmxz.skyrail_on_call.train.template.TrainTemplates;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import javax.annotation.Nonnull;
import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import com.xkmxz.skyrail_on_call.train.template.RequiredMod;
import net.minecraft.resources.ResourceLocation;
import static com.xkmxz.skyrail_on_call.client.screen.ModConfigScreen.*;
import net.minecraft.client.gui.screens.ConfirmLinkScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import static com.xkmxz.skyrail_on_call.client.screen.ConfigLabels.label;

final class SeriesDependenciesScreen extends ConfigScreen {
    private record Row(Component name, Component detail, int color, URI link) {}
    private final Screen parent;
    private final List<Row> rows = new ArrayList<>();
    private final Component status;
    private int page;
    private boolean remote;

    SeriesDependenciesScreen(Screen parent, Entry entry) {
        super(label("dependencies_title", Component.literal(entry.name())));
        this.parent = parent;
        remote = true;
        status = label("remote_source").copy().append(" · ").append(entry.id());
        for (String line : entry.dependencies().lines().toList()) {
            boolean present = line.startsWith("✓ ");
            rows.add(new Row(Component.literal(line), label(present ? "remote_present" : "remote_missing"),
                present ? GREEN : 0xFFFF9184, null));
        }
    }

    SeriesDependenciesScreen(Screen parent, String id) {
        this(parent, TrainTemplates.groupLabel(id, null), TrainTemplates.requiredMods(id),
            TrainTemplates.missingSeriesBlocks().getOrDefault(id, List.of()));
    }

    SeriesDependenciesScreen(Screen parent, Component name, List<RequiredMod> mods, List<ResourceLocation> blocks) {
        super(label("dependencies_title", name));
        this.parent = parent;
        long installed = mods.stream().filter(RequiredMod::installed).count();
        for (var mod : mods) {
            boolean present = mod.installed();
            rows.add(new Row(Component.literal((present ? "✓  " : "×  ") + mod.name()),
                label(present ? "dependency_installed" : "dependency_missing", mod.id()),
                present ? GREEN : 0xFFFF9184, mod.download()));
        }
        for (var block : blocks) {
            rows.add(new Row(label("dependency_block", block.toString()),
                mods.stream().anyMatch(mod -> mod.id().equals(block.getNamespace()))
                    ? Component.literal(block.getNamespace()) : label("dependency_inferred", block.getNamespace()),
                0xFFFF9184, null));
        }
        status = !blocks.isEmpty() ? label("missing_block_count", blocks.size())
            : label(installed == mods.size() ? "dependencies_ready" : "dependencies_unavailable", installed, mods.size());
    }

    private static final int PAGE_SIZE = 5;

    @Override
    protected void layoutScreen() {
        for (int i = 0; i < PAGE_SIZE && page + i < rows.size(); i++) {
            var row = rows.get(page + i);
            int y = 74 + i * 32;
            var details = new ConfigButton(96, y, row.link == null ? 321 : 250, 29, row.name, CARD, () -> {}, false);
            details.describe(row.name.copy().append("\n").append(row.detail));
            addRenderableWidget(details);
            var client = minecraft;
            if (row.link != null && client != null) {
                addRenderableWidget(new ConfigButton(351, y + 6, 59, 17, label("dependency_download"), BRONZE,
                    () -> client.setScreen(new ConfirmLinkScreen(open -> {
                        if (open) Util.getPlatform().openUri(row.link);
                        client.setScreen(this);
                    }, row.link.toString(), false)))).describe(Component.literal(row.link.toString()));
            }
        }
        addRenderableWidget(new ConfigButton(96, 254, 21, 15, Component.literal("‹"), METAL,
            () -> changePage(-1))).active = page > 0;
        addRenderableWidget(new ConfigButton(120, 254, 21, 15, Component.literal("›"), METAL,
            () -> changePage(1))).active = page + PAGE_SIZE < rows.size();
        addRenderableWidget(new ConfigButton(375, 254, 47, 15, label("back"), METAL, this::onClose));
    }

    private void changePage(int direction) {
        page += direction * PAGE_SIZE;
        rebuildWidgets();
    }

    @Override
    public void onClose() {
        if (minecraft != null) minecraft.setScreen(parent);
    }

    @Override
    public void renderBackground(@Nonnull GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        configFrame(g);
        drawNavigation(g, parent instanceof ModConfigScreen config ? config.section() : "assets");
        text(g, font, label("title"), 10, 7, 250, INK);
        text(g, font, label(remote ? "remote" : "local_config"), 373, 7, 35, INK);
        text(g, font, Component.literal("Esc"), 411, 7, 17, INK);
        text(g, font, title, 97, 37, 317, TEXT);
        text(g, font, status, 97, 53, 317, MUTED);
        g.fill(97, 66, 415, 67, RULE);
        for (int i = 0; i < PAGE_SIZE && page + i < rows.size(); i++) {
            var row = rows.get(page + i);
            int y = 74 + i * 32;
            g.fill(96, y, 417, y + 29, row.color == GREEN ? 0xFF2D3328 : 0xFF412725);
            g.fill(96, y, 98, y + 29, row.color);
            int width = row.link == null ? 307 : 241;
            text(g, font, row.name, 104, y + 5, width, row.color);
            text(g, font, row.detail, 104, y + 17, width, MUTED);
        }
    }
}
