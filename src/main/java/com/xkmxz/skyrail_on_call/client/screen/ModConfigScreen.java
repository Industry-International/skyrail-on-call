package com.xkmxz.skyrail_on_call.client.screen;

import static com.xkmxz.skyrail_on_call.client.screen.ClaimGui.*;
import static com.xkmxz.skyrail_on_call.client.screen.ConfigLabels.label;

import com.xkmxz.skyrail_on_call.config.Config;
import com.xkmxz.skyrail_on_call.config.TrainGeneration;
import com.xkmxz.skyrail_on_call.train.template.TrainTemplates;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.options.controls.KeyBindsScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.core.registries.BuiltInRegistries;

public final class ModConfigScreen extends Screen {
    private enum Page {
        OVERVIEW("overview"), RUN("run"), GENERATION("generation"), CLAIM("claim"),
        NAMES("names"), ASSETS("assets"), KEYS("keys");

        final String key;
        Page(String key) { this.key = key; }
    }

    private record Caption(Component text, int x, int y, int width, int color) {}
    private record Panel(int x, int y, int width, int height, int color) {}
    private record TreeRow(String pack, String id) {}

    private static final int ROW = 21;
    private final Screen parent;
    private final List<Caption> captions = new ArrayList<>();
    private final List<Panel> panels = new ArrayList<>();
    private final Set<String> expanded = new HashSet<>();
    private final Map<String, Integer> packs = new LinkedHashMap<>();
    private final Map<String, Integer> groups = new LinkedHashMap<>();
    private final Map<String, Integer> inactivePackWeights = new LinkedHashMap<>();
    private Map<String, Component> choices = Map.of();
    private Page page = Page.OVERVIEW;
    private ConfigAssets assets;
    private ConfigNames names;
    private boolean enableTab;
    private int treeOffset;
    private int x, y, w, h, left, right, body;
    private String timeout, speed, stop, limit, item, cost;
    private Component feedback = Component.empty();

    public ModConfigScreen(Screen parent) {
        super(label("title"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        if (names == null) {
            names = new ConfigNames(this);
            assets = new ConfigAssets(this);
            if (editable()) {
                var saved = Config.settings();
                timeout = Integer.toString(saved.emptySeconds());
                speed = Double.toString(saved.maxSpeed());
                stop = Integer.toString(saved.stopSeconds());
                limit = Integer.toString(saved.claimLimit());
                item = saved.costItem().toString();
                cost = Integer.toString(saved.costCount());
                packs.putAll(saved.generation().packs());
                groups.putAll(saved.generation().groups());
            }
        }
        redraw();
    }

    boolean editable() {
        return Config.isLoaded() && (minecraft.level == null || minecraft.hasSingleplayerServer());
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
    }

    void redraw() {
        clearWidgets();
        captions.clear();
        panels.clear();
        visibleChances.clear();
        w = Math.min(width - 12, 490);
        h = Math.min(height - 10, 312);
        x = (width - w) / 2;
        y = (height - h) / 2;
        left = x + Math.min(110, w / 4 + 8);
        right = x + w - 10;
        body = y + 49;
        for (Page entry : Page.values()) {
            button(x + 9, y + 30 + entry.ordinal() * 20, left - x - 22, label(entry.key),
                entry == page ? AMBER : BRONZE, () -> select(entry));
        }
        caption(title, x + 9, y + 8, w - 118, INK);
        caption(label(page == Page.KEYS ? "local" : editable() ? "local_config" : "readonly"),
            right - 98, y + 8, 98, INK);
        caption(label(page.key), left, y + 31, right - left, AMBER);
        if (!feedback.getString().isEmpty()) caption(feedback, x + 9, y + h - 20, w - 126, INK);
        switch (page) {
            case OVERVIEW -> overview();
            case RUN -> run();
            case GENERATION -> generation();
            case CLAIM -> claim();
            case NAMES -> names.render();
            case ASSETS -> assets.render();
            case KEYS -> keys();
        }
    }

    private void select(Page entry) {
        page = entry;
        feedback = Component.empty();
        treeOffset = 0;
        if (editable() && (entry == Page.GENERATION || entry == Page.ASSETS)) refreshChoices();
        redraw();
    }

    void refreshChoices() { choices = TrainTemplates.choices(); }
    Map<String, Component> choices() { return choices; }
    int left() { return left; }
    int right() { return right; }
    int body() { return body; }
    int footer() { return y + h - 24; }
    net.minecraft.client.Minecraft game() { return minecraft; }

    void message(Component message) {
        feedback = message;
        redraw();
    }

    void caption(Component text, int x, int y, int width, int color) {
        captions.add(new Caption(text, x, y, width, color));
    }

    void row(int x, int y, int width, int height, int color) {
        panels.add(new Panel(x, y, width, height, color));
    }

    MetalButton button(int x, int y, int width, Component text, int color, Runnable action) {
        return addRenderableWidget(new MetalButton(x, y, width, 17, text, color, action));
    }

    EditBox field(int x, int y, int width, Component label, String value, int maxLength,
                  java.util.function.Consumer<String> responder) {
        var box = new EditBox(font, x, y, width, 16, label);
        box.setMaxLength(maxLength);
        box.setValue(value);
        box.setResponder(responder);
        return addRenderableWidget(box);
    }

    void actions(Component apply, Runnable action, boolean enabled) {
        button(right - 112, footer(), 51, label("cancel"), METAL, this::onClose);
        button(right - 57, footer(), 57, apply, AMBER, action).active = enabled;
    }

    private void overview() {
        int cell = (right - left - 6) / 2;
        for (int i = 1; i < Page.values().length; i++) {
            Page target = Page.values()[i];
            int px = left + (i - 1) % 2 * (cell + 6);
            int py = body + (i - 1) / 2 * 36;
            row(px, py, cell, 32, WELL);
            button(px + 3, py + 2, cell - 6, label(target.key), BRONZE, () -> select(target));
            caption(label(target.key + "_source"), px + 5, py + 21, cell - 10, MUTED);
        }
        caption(label("config_path"), left, body + 113, right - left, MUTED);
    }

    private void run() {
        setting(0, "timeout", "timeout_unit", timeout, value -> timeout = value);
        setting(1, "speed", "speed_unit", speed, value -> speed = value);
        setting(2, "stop", "stop_unit", stop, value -> stop = value);
        commonActions();
    }

    private void claim() {
        setting(0, "limit", "limit_unit", limit, value -> limit = value);
        setting(1, "cost_item", null, item, value -> item = value);
        setting(2, "cost_count", "cost_count_unit", cost, value -> cost = value);
        commonActions();
    }

    private void setting(int index, String key, String unit, String value, java.util.function.Consumer<String> change) {
        int py = body + index * 38;
        int available = right - left;
        int fieldWidth = Math.max(62, available * 42 / 100);
        int fieldX = right - fieldWidth - 5;
        row(left, py, available, 34, WELL);
        caption(label(key), left + 5, py + 5, fieldX - left - 9, TEXT);
        var display = field(fieldX, py + 4, fieldWidth, label(key), editable() ? value : "—", 128, change);
        display.setEditable(editable());
        caption(label(unit == null ? key + "_hint" : unit), left + 5, py + 21, available - 10, MUTED);
    }

    private void commonActions() {
        actions(label("apply"), this::save, editable());
        if (!editable()) caption(label("server_hint"), left, body + 118, right - left, MUTED);
    }

    private void save() {
        if (!editable()) return;
        try {
            int empty = Integer.parseInt(timeout);
            double max = Double.parseDouble(speed);
            int dwell = Integer.parseInt(stop);
            int cap = Integer.parseInt(limit);
            int count = Integer.parseInt(cost);
            ResourceLocation resource = ResourceLocation.tryParse(item);
            if (empty < 1 || !Double.isFinite(max) || max < 1 || max > 40
                || dwell < 1 || dwell > Config.MAX_STATION_STOP_SECONDS || cap < 0 || count < 1
                || resource == null || !BuiltInRegistries.ITEM.containsKey(resource)
                || resource.equals(ResourceLocation.withDefaultNamespace("air"))) {
                message(label("invalid_values"));
                return;
            }
            var next = new Config.Settings(empty, max, dwell, cap, resource, count, generationDraft());
            var server = minecraft.getSingleplayerServer();
            if (server != null) {
                server.execute(() -> {
                    try {
                        Config.save(next);
                        minecraft.execute(() -> message(label("saved")));
                    } catch (RuntimeException error) {
                        minecraft.execute(() -> message(label("save_failed")));
                    }
                });
            } else {
                Config.save(next);
                message(label("saved"));
            }
        } catch (NumberFormatException error) {
            message(label("invalid_values"));
        } catch (RuntimeException error) {
            message(label("save_failed"));
        }
    }

    private TrainGeneration generationDraft() { return new TrainGeneration(packs, groups); }

    private void generation() {
        commonActions();
        if (!editable()) return;
        int available = right - left;
        button(left, body, available / 2 - 2, label("probability"), enableTab ? METAL : AMBER, () -> switchTab(false));
        button(left + available / 2 + 2, body, available / 2 - 2, label("enabled"), enableTab ? AMBER : METAL, () -> switchTab(true));
        Map<String, List<String>> tree = new LinkedHashMap<>();
        choices.keySet().forEach(id -> tree.computeIfAbsent(TrainGeneration.packOf(id), key -> new ArrayList<>()).add(id));
        var probabilities = generationDraft().probabilities(choices.keySet());
        var rows = new ArrayList<TreeRow>();
        tree.forEach((pack, children) -> {
            if (enableTab || children.stream().anyMatch(probabilities::containsKey)) {
                rows.add(new TreeRow(pack, null));
                if (expanded.contains(pack)) for (String id : children) {
                    if (enableTab || probabilities.containsKey(id)) rows.add(new TreeRow(pack, id));
                }
            }
        });

        int pageSize = Math.max(1, (footer() - body - 44) / ROW);
        treeOffset = Math.clamp(treeOffset, 0, Math.max(0, rows.size() - pageSize));
        int last = Math.min(rows.size(), treeOffset + pageSize);
        for (int i = treeOffset; i < last; i++) {
            TreeRow entry = rows.get(i);
            int py = body + 22 + (i - treeOffset) * ROW;
            if (entry.id == null) packRow(entry.pack, tree.get(entry.pack), probabilities, py);
            else groupRow(entry.id, probabilities, py);
        }
        int bar = footer() - 21;
        caption(label(probabilities.isEmpty() ? "empty_pool" : "active_groups", probabilities.size()),
            left, bar + 4, available - 48, probabilities.isEmpty() ? AMBER : MUTED);
        button(right - 42, bar, 19, Component.literal("▲"), METAL, () -> scrollTree(-1)).active = treeOffset > 0;
        button(right - 20, bar, 19, Component.literal("▼"), METAL, () -> scrollTree(1)).active = last < rows.size();
    }

    private void switchTab(boolean enabled) {
        enableTab = enabled;
        treeOffset = 0;
        redraw();
    }

    private void scrollTree(int step) {
        treeOffset = Math.max(0, treeOffset + step);
        redraw();
    }

    private void packRow(String pack, List<String> ids, Map<String, Double> odds, int py) {
        int controls = enableTab ? 132 : 168;
        button(left, py, right - left - controls - 3, Component.literal(expanded.contains(pack) ? "▾ " : "▸ ")
            .append(TrainTemplates.packLabel(pack)), BRONZE, () -> {
                if (!expanded.add(pack)) expanded.remove(pack);
                redraw();
            });
        if (enableTab) {
            long count = ids.stream().filter(id -> groups.getOrDefault(id, 0) > 0).count();
            caption(Component.literal(count + "/" + ids.size()), right - 129, py + 4, 31, MUTED);
            button(right - 96, py, 45, label("all_on"), AMBER, () -> bulk(ids, true));
            button(right - 48, py, 47, label("all_off"), METAL, () -> bulk(ids, false));
            return;
        }
        int weight = packs.getOrDefault(pack, 0);
        var mode = button(right - 166, py, 61, label(weight > 0 ? "pack_mode" : "direct_mode"),
            weight > 0 ? AMBER : METAL, () -> {
                if (weight > 0) {
                    inactivePackWeights.put(pack, weight);
                    packs.remove(pack);
                } else packs.put(pack, inactivePackWeights.getOrDefault(pack, 1));
                redraw();
            });
        mode.active = !pack.isEmpty();
        mode.describe(label(weight > 0 ? "pack_mode_hint" : "direct_mode_hint"));
        if (weight > 0) weight(py, weight, value -> packs.put(pack, value));
        double probability = ids.stream().mapToDouble(id -> odds.getOrDefault(id, 0d)).sum();
        chance(py, probability);
    }

    private void bulk(List<String> ids, boolean enabled) {
        ids.forEach(id -> groups.put(id, Math.abs(groups.getOrDefault(id, 1)) * (enabled ? 1 : -1)));
        redraw();
    }

    private void groupRow(String id, Map<String, Double> odds, int py) {
        row(left + 8, py, right - left - 8, 17, WELL);
        var label = TrainTemplates.groupLabel(id, choices.get(id));
        caption(label, left + 15, py + 4, right - left - (enableTab ? 88 : 125), TEXT);
        int value = groups.getOrDefault(id, -1);
        if (enableTab) {
            button(right - 69, py, 68, label(value > 0 ? "on" : "off"), value > 0 ? AMBER : METAL,
                () -> bulk(List.of(id), value < 0)).describe(Component.literal(id));
        } else {
            weight(py, value, next -> groups.put(id, next));
            chance(py, odds.getOrDefault(id, 0d));
        }
    }

    private void weight(int py, int value, java.util.function.IntConsumer change) {
        button(right - 103, py, 14, Component.literal("−"), METAL, () -> {
            change.accept(Math.max(1, value - 1));
            redraw();
        });
        var field = field(right - 87, py, 37, label("weight"), Integer.toString(value), 7, text -> {
            try {
                int weight = Integer.parseInt(text);
                if (weight < 1 || weight > TrainGeneration.MAX_WEIGHT) return;
                change.accept(weight);
                refreshChances();
            } catch (NumberFormatException ignored) {
                // An incomplete entry keeps the most recent valid weight.
            }
        });
        field.setFilter(text -> text.chars().allMatch(ch -> ch >= '0' && ch <= '9'));
        button(right - 48, py, 14, Component.literal("+"), METAL, () -> {
            change.accept(Math.min(TrainGeneration.MAX_WEIGHT, value + 1));
            redraw();
        });
    }

    private final Map<Integer, Double> visibleChances = new LinkedHashMap<>();
    private void chance(int py, double probability) { visibleChances.put(py, probability); }
    private void refreshChances() {
        var odds = generationDraft().probabilities(choices.keySet());
        var tree = new LinkedHashMap<String, List<String>>();
        choices.keySet().forEach(id -> {
            if (odds.containsKey(id)) tree.computeIfAbsent(TrainGeneration.packOf(id), key -> new ArrayList<>()).add(id);
        });
        List<Double> values = new ArrayList<>();
        tree.forEach((pack, ids) -> {
            values.add(ids.stream().mapToDouble(odds::get).sum());
            if (expanded.contains(pack)) ids.forEach(id -> values.add(odds.get(id)));
        });
        int i = treeOffset;
        for (var row : visibleChances.entrySet()) row.setValue(values.get(i++));
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double horizontal, double vertical) {
        if (vertical != 0 && page == Page.GENERATION && editable() && mx >= left && mx <= right && my >= body && my < footer()) {
            scrollTree(vertical > 0 ? -1 : 1);
            return true;
        }
        return super.mouseScrolled(mx, my, horizontal, vertical);
    }

    private void keys() {
        int line = body + 3;
        for (String key : List.of("cruise", "station")) {
            caption(Component.translatable("key.skyrail_on_call." + key), left, line, right - left - 46, TEXT);
            var mapping = java.util.Arrays.stream(minecraft.options.keyMappings)
                .filter(binding -> binding.getName().equals("key.skyrail_on_call." + key)).findFirst();
            int py = line;
            mapping.ifPresent(value -> caption(value.getTranslatedKeyMessage(), right - 43, py, 43, AMBER));
            caption(label(key + "_hint"), left, line + 13, right - left, MUTED);
            line += 35;
        }
        button(left, line, Math.min(155, right - left), label("open_keys"), AMBER,
            () -> minecraft.setScreen(new KeyBindsScreen(this, minecraft.options)));
    }

    @Override
    public void onFilesDrop(List<java.nio.file.Path> files) {
        if (page == Page.ASSETS && editable()) assets.drop(files);
    }

    @Override
    public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.renderBackground(graphics, mouseX, mouseY, partialTick);
        panel(graphics, x, y, w, h, METAL, false);
        panel(graphics, x + 5, y + 24, left - x - 12, h - 52, WELL, true);
        panel(graphics, left - 5, y + 24, right - left + 11, h - 52, 0xFF25241F, true);
        for (var box : panels) panel(graphics, box.x, box.y, box.width, box.height, box.color, true);
        for (var line : captions) text(graphics, font, line.text, line.x, line.y, line.width, line.color);
        if (page == Page.GENERATION && !enableTab && editable()) {
            visibleChances.forEach((py, probability) -> text(graphics, font,
                Component.literal(String.format(java.util.Locale.ROOT, "%.1f%%", probability * 100)),
                right - 31, py + 4, 31, AMBER));
        }
        if (page == Page.NAMES) names.renderPreview(graphics, font);
    }
}
