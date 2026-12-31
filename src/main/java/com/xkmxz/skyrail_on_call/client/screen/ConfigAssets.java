package com.xkmxz.skyrail_on_call.client.screen;

import static com.xkmxz.skyrail_on_call.client.screen.ConfigLabels.label;
import static com.xkmxz.skyrail_on_call.client.screen.ConfigScreen.*;

import com.google.gson.JsonElement;
import com.xkmxz.skyrail_on_call.config.TrainGeneration;
import com.xkmxz.skyrail_on_call.train.state.ClaimCost;
import com.xkmxz.skyrail_on_call.train.template.RequiredMod;
import com.xkmxz.skyrail_on_call.train.template.StylePackDraft;
import com.xkmxz.skyrail_on_call.train.template.TemplateValidationException;
import com.xkmxz.skyrail_on_call.train.template.TrainSeries;
import com.xkmxz.skyrail_on_call.train.template.TrainTemplates;
import java.io.IOException;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Stream;
import net.minecraft.Util;
import net.minecraft.network.chat.Component;

final class ConfigAssets {
    interface ImportAction {
        void accept(StylePackDraft selected) throws IOException;
    }

    private final ModConfigScreen screen;
    private final Set<String> selected = new HashSet<>();
    private int offset;
    private String pack, inspected;
    private StylePackDraft pending;
    private StylePackDraft.Inspection inspection;
    private ImportAction action;

    ConfigAssets(ModConfigScreen screen) { this.screen = screen; }

    @SuppressWarnings("resource")
    void render() {
        if (!screen.editable()) {
            screen.heading(label("assets"), label("readonly_hint"));
            screen.back(screen::onClose);
            return;
        }
        if (inspected != null) {
            var series = pending == null ? TrainTemplates.selection(inspected) : inspection.available().get(inspected);
            if (series != null) {
                formation(series);
                return;
            }
            inspected = null;
        }
        if (pending != null) {
            importList();
            return;
        }
        boolean root = pack == null;
        screen.heading(label("assets"), label("packs_hint"));
        screen.caption(root ? label("editor_installed_packs") : TrainTemplates.packLabel(pack), 97, 76, 267, AMBER);
        List<String> ids = root ? TrainTemplates.stylePackSources().keySet().stream().sorted().toList() : groups(pack);
        int end = paginate(ids.size());
        for (int i = offset; i < end; i++) {
            String id = ids.get(i);
            int y = 92 + (i - offset) * 28;
            var name = root ? TrainTemplates.packLabel(id) : TrainTemplates.groupLabel(id, screen.choices().get(id));
            boolean missing = !root && TrainTemplates.unavailableSeries().contains(id);
            screen.row(96, y, 321, 25, CARD);
            screen.caption(name, 103, y + 3, 219, missing ? 0xFFFF9184 : TEXT);
            var detail = root ? label("pack_file", TrainTemplates.stylePackSources().get(id).getFileName().toString(),
                groups(id).size()) : Component.literal(id);
            screen.caption(detail, 103, y + 15, 219, MUTED);
            screen.button(330, y + 5, 80, label(root ? "view_series" : missing ? "dependencies" : "view_formation"),
                missing ? AMBER : BRONZE, () -> {
                    if (missing) {
                        screen.game().setScreen(new SeriesDependenciesScreen(screen, id));
                        return;
                    }
                    if (root) {
                        pack = id;
                        offset = 0;
                    } else inspected = id;
                    screen.redraw();
                }).describe(name.copy().append("\n").append(detail));
        }
        int bar = 95 + 28 * Math.max(1, end - offset);
        screen.button(96, bar, 64, label("import_zip"), AMBER, () -> choose(null));
        screen.button(164, bar, 65, label("open_folder"), METAL, () ->
            Util.getPlatform().openFile(TrainTemplates.stylePackDirectory().toFile()));
        if (root) screen.notice(202, label("packs_notice"), label("packs_existing"));
        else {
            String description = TrainTemplates.packDescription(pack, screen.game().options.languageCode);
            if (!description.isBlank()) {
                var text = Component.literal(description);
                screen.button(96, 198, 321, label("pack_description"), BRONZE,
                    () -> screen.game().setScreen(new net.minecraft.client.gui.screens.AlertScreen(
                        () -> screen.game().setScreen(screen), TrainTemplates.packLabel(pack), text))).describe(text);
                screen.caption(text, 96, 222, 321, MUTED);
            }
        }
        screen.footerNote(label("drop_zip"));
        screen.back(root ? screen::onClose : this::reset);
    }

    private List<String> groups(String id) {
        return Stream.concat(screen.choices().keySet().stream(), TrainTemplates.unavailableSeries().stream())
            .filter(key -> TrainGeneration.packOf(key).equals(id)).toList();
    }

    private int paginate(int size) {
        offset = Math.clamp(offset, 0, Math.max(0, size - 1) / 3 * 3);
        if (size > 3) {
            screen.button(370, 73, 20, Component.literal("‹"), BRONZE, () -> turn(-3)).active = offset > 0;
            screen.button(394, 73, 20, Component.literal("›"), BRONZE, () -> turn(3)).active = offset + 3 < size;
        }
        return Math.min(offset + 3, size);
    }

    private void turn(int step) {
        offset += step;
        screen.redraw();
    }

    void choose(ImportAction action) {
        screen.chooseFile(label("import_zip"), "zip", null, path -> open(path, action));
    }

    void drop(List<Path> files) {
        if (files.size() == 1 && files.getFirst().toString().toLowerCase(Locale.ROOT).endsWith(".zip")) {
            open(files.getFirst(), null);
        } else screen.message(label("drop_zip"));
    }

    private void open(Path path, ImportAction action) {
        try {
            var draft = StylePackDraft.open(path);
            inspection = draft.inspect();
            pending = draft;
            this.action = action;
            selected.clear();
            inspected = null;
            offset = 0;
            screen.message(Component.empty());
        } catch (IOException | RuntimeException invalid) {
            screen.message(label("invalid_asset"));
        }
    }

    boolean importingIntoEditor() { return action != null; }

    private String name(String key, String fallback) {
        //noinspection resource
        String value = pending.translation(screen.game().options.languageCode, key);
        if (value.isBlank()) value = pending.translation("en_us", key);
        return value.isBlank() ? fallback : value;
    }

    private void importList() {
        screen.heading(label("import_series"), Component.literal(name("pack." + pending.id() + ".name", pending.id())));
        screen.caption(label("choose_series"), 97, 76, 260, AMBER);
        int end = paginate(pending.series().size());
        for (int i = offset; i < end; i++) {
            var entry = pending.series().get(i).getAsJsonObject();
            String key = entry.get("id").getAsString();
            String id = pending.id() + ":" + key;
            var title = Component.literal(name("series." + pending.id() + "." + key, key));
            int y = 94 + (i - offset) * 36;
            boolean checked = selected.contains(key);
            boolean missing = !inspection.available().containsKey(id);
            screen.row(96, y, 321, 32, checked ? 0xFF473922 : CARD);
            screen.button(102, y + 8, 17, Component.literal(checked ? "✓" : "□"), checked ? AMBER : METAL, () -> {
                if (!selected.add(key)) selected.remove(key);
                screen.redraw();
            });
            screen.caption(title, 126, y + 5, 195, checked ? AMBER : TEXT);
            screen.caption(Component.literal(key), 126, y + 18, 195, MUTED);
            screen.button(330, y + 8, 80, label(missing ? "dependencies" : "view_formation"), missing ? AMBER : BRONZE,
                () -> {
                    if (missing) {
                        //noinspection resource
                        screen.game().setScreen(new SeriesDependenciesScreen(screen, title, RequiredMod.read(entry),
                            inspection.missing().getOrDefault(id, List.of())));
                    } else {
                        inspected = id;
                        screen.redraw();
                    }
                });
        }
        screen.caption(label("selected_series", selected.size(), pending.series().size()), 97, 216, 319, AMBER);
        screen.footerNote(label("import_hint"));
        screen.button(313, 254, 46, label("cancel"), METAL, this::reset);
        screen.button(362, 254, 60, label("confirm_import"), AMBER, this::commit).active = !selected.isEmpty();
    }

    private void reset() {
        pending = null;
        inspection = null;
        action = null;
        inspected = pack = null;
        offset = 0;
        screen.message(Component.empty());
    }

    private void commit() {
        try {
            var draft = pending.selected(selected);
            if (action == null) {
                draft.install();
                screen.refreshChoices();
                reset();
                screen.message(label("series_installed"));
            } else {
                action.accept(draft);
                reset();
            }
        } catch (TemplateValidationException invalid) {
            screen.message(invalid.reason());
        } catch (IOException | RuntimeException invalid) {
            screen.message(label("import_failed"));
        }
    }

    @SuppressWarnings("resource")
    private void formation(TrainSeries series) {
        var parts = series.formation();
        var middle = parts.stream().skip(1).filter(part -> !part.tail()).toList();
        var tail = parts.stream().filter(TrainSeries.CarriageRange::tail).findFirst();
        screen.heading(series.label(), label("formation_id", inspected));
        screen.button(337, 72, 80, label("dependencies"), BRONZE, () -> {
            if (pending == null) screen.game().setScreen(new SeriesDependenciesScreen(screen, inspected));
            else {
                var entry = pending.series().asList().stream().map(JsonElement::getAsJsonObject)
                    .filter(e -> inspected.equals(pending.id() + ":" + e.get("id").getAsString())).findFirst().orElseThrow();
                screen.game().setScreen(new SeriesDependenciesScreen(screen, series.label(), RequiredMod.read(entry), List.of()));
            }
        });
        partCard(96, "formation_head", parts.getFirst().blueprint().name(), "1");
        screen.caption(Component.literal("→"), 195, 114, 11, AMBER);
        screen.caption(Component.literal("→"), 306, 114, 11, AMBER);
        String detail = middle.stream().map(p -> p.blueprint().name() + " ×" + range(p.min(), p.max()))
            .collect(java.util.stream.Collectors.joining(" → "));
        partCard(207, "formation_middle", detail, range(middle.stream().mapToInt(TrainSeries.CarriageRange::min).sum(),
            middle.stream().mapToInt(TrainSeries.CarriageRange::max).sum()));
        partCard(318, "formation_tail", tail.map(p -> p.blueprint().name()).orElse("—"), tail.isPresent() ? "1" : "0");
        screen.caption(series.preview(), 96, 156, 321, TEXT);
        screen.row(96, 173, 321, 28, CARD);
        screen.caption(label("formation_validation_note"), 103, 183, 306, GREEN);
        var cost = series.claimCost() == null ? ClaimCost.configuredDefault() : series.claimCost();
        screen.row(96, 206, 321, 28, CARD);
        screen.caption(label(series.claimCost() == null ? "claim_cost" : "series_claim_cost").copy()
            .append("   ").append(label("claim_fee", cost.count(), cost.item().getDescription())), 103, 216, 306, AMBER);
        screen.back(() -> {
            inspected = null;
            screen.redraw();
        });
    }

    private void partCard(int x, String key, String detail, String count) {
        screen.card(x, 95, 98, 51, label(key), () -> {}).describe(Component.literal(detail));
        screen.caption(label(key), x + 6, 102, 86, AMBER);
        screen.caption(Component.literal(detail), x + 6, 116, 86, TEXT);
        screen.caption(label("carriage_count", count), x + 6, 130, 86, MUTED);
    }

    private static String range(int min, int max) {
        return min == max ? Integer.toString(min) : min + "–" + max;
    }
}
