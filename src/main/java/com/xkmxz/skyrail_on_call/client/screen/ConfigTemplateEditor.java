package com.xkmxz.skyrail_on_call.client.screen;

import static com.xkmxz.skyrail_on_call.client.screen.ClaimGui.*;
import static com.xkmxz.skyrail_on_call.client.screen.ConfigLabels.label;

import com.google.gson.JsonArray;
import com.xkmxz.skyrail_on_call.train.template.RequiredMod;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.xkmxz.skyrail_on_call.train.state.ClaimCost;
import com.xkmxz.skyrail_on_call.train.template.BlueprintClaimCosts;
import com.xkmxz.skyrail_on_call.train.template.CapturedTemplates;
import com.xkmxz.skyrail_on_call.train.template.StylePackDraft;
import com.xkmxz.skyrail_on_call.train.template.TemplateValidationException;
import com.xkmxz.skyrail_on_call.train.template.TrainSeries;
import com.xkmxz.skyrail_on_call.train.template.TrainTemplates;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Stream;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;

final class ConfigTemplateEditor {
    private static final List<Direction> FRONTS = List.of(Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST);
    private static final int CARD = 0xFF302D26;
    private final ModConfigScreen screen;
    private final PackEditor pack = new PackEditor();
    private final BlueprintEditor blueprint = new BlueprintEditor();
    private final Fee packFee = new Fee();
    private final Fee blueprintFee = new Fee();
    private boolean single;
    private List<Component> preview = List.of();
    private TrainTemplates.Preview vehiclePreview;
    private List<String> formationPreview = List.of();

    ConfigTemplateEditor(ModConfigScreen screen) { this.screen = screen; }

    void layout() {
        preview = List.of();
        vehiclePreview = null;
        formationPreview = List.of();
        if (!screen.editable()) {
            screen.heading(label("template_editor"), label("readonly_hint"));
            screen.back(screen::onClose);
            return;
        }
        button(96, 34, 137, "editor_pack", single ? BRONZE : AMBER, () -> tab(false));
        button(237, 34, 111, "editor_nbt", single ? AMBER : BRONZE, () -> tab(true));
        if (single) blueprint.layout();
        else pack.layout();
    }

    private void tab(boolean single) {
        this.single = single;
        screen.message(Component.empty());
    }

    void drawPreview(GuiGraphics g, Font font) {
        for (int i = 0; i < preview.size(); i++) {
            int y = 75 + i * 12 + (vehiclePreview != null && i > 0 ? 47 : 0)
                + (!formationPreview.isEmpty() && i > 1 ? 15 : 0);
            text(g, font, preview.get(i), 297, y, 115, i == 0 ? AMBER : TEXT);
        }
        if (!formationPreview.isEmpty()) {
            int x = 298;
            for (String quantity : formationPreview) {
                ModConfigScreen.configPanel(g, x, 98, 21, 12, BRONZE, AMBER, INK);
                text(g, font, Component.literal(quantity), x + 3, 100, 16, TEXT);
                g.fill(x + 3, 109, x + 7, 111, MUTED);
                g.fill(x + 14, 109, x + 18, 111, MUTED);
                x += 23;
            }
        }
        if (vehiclePreview == null) return;
        int spacing = vehiclePreview.template().bogeySpacing();
        int leftBogey = 352 - spacing * 2, rightBogey = 352 + spacing * 2;
        ModConfigScreen.configPanel(g, 300, 102, 104, 17, BRONZE, AMBER, INK);
        for (int x = 306; x <= 390; x += 14) g.fill(x, 106, x + 8, 111, MUTED);
        for (int x : new int[] {leftBogey, rightBogey}) g.fill(x - 4, 118, x + 4, 123, METAL);
        g.fill(leftBogey, 129, rightBogey + 1, 130, MUTED);
        text(g, font, Component.empty().append(direction(vehiclePreview.front())).append(" →"), 372, 90, 40, AMBER);
    }

    private void button(int x, int y, int w, String key, int color, Runnable action) {
        screen.button(x, y, w, label(key), color, action);
    }

    private void caption(String key, int x, int y, int w) {
        screen.caption(label(key), x, y, w, MUTED);
    }

    private void panel(int x, int width) { screen.row(x, 56, width, 184, CARD); }

    private void error(Exception failure) {
        screen.message(reason(failure));
    }

    private Component reason(Exception failure) {
        if (failure instanceof TemplateValidationException invalid) return invalid.reason();
        String detail = failure.getMessage();
        return detail == null || detail.isBlank() ? label("editor_invalid") : label("editor_error", detail);
    }

    private void confirm(Component detail, Runnable action) {
        screen.game().setScreen(new ConfirmScreen(accepted -> {
            screen.game().setScreen(screen);
            if (accepted && screen.editable()) action.run();
        }, label("editor_confirm"), detail));
    }

    private final class Fee {
        private boolean custom;
        private String item, count;

        void load(ClaimCost value) {
            custom = value != null;
            if (!custom) value = ClaimCost.configuredDefault();
            item = BuiltInRegistries.ITEM.getKey(value.item()).toString();
            count = Integer.toString(value.count());
        }

        void layout(int x, int y, int width, Runnable update) {
            caption("claim_cost", x, y, width);
            button(x, y + 12, width / 2 - 2, "use_default_cost", custom ? BRONZE : AMBER, () -> toggle(false, update));
            button(x + width / 2, y + 12, width / 2, "custom_cost", custom ? AMBER : BRONZE, () -> toggle(true, update));
            if (!custom) return;
            screen.itemPicker(x + 21, y + 30, width - 21, item, value -> {
                item = value;
                update.run();
            });
            caption("cost_count", x, y + 53, width - 43);
            screen.field(x + width - 42, y + 49, 42, label("cost_count"), count, 10, value -> {
                count = value;
                update.run();
            });
        }

        private void toggle(boolean enabled, Runnable update) {
            custom = enabled;
            update.run();
            screen.redraw();
        }

        JsonObject definition(String id) { return BlueprintClaimCosts.cost(id, custom, item, count); }

        Component effective() {
            if (!custom) {
                var cost = ClaimCost.configuredDefault();
                return label("claim_fee", cost.count(), cost.item().getDescription());
            }
            var id = net.minecraft.resources.ResourceLocation.tryParse(item);
            return id == null ? label("editor_invalid") :
                label("claim_fee", count, BuiltInRegistries.ITEM.get(id).getDescription());
        }
    }

    private final class BlueprintEditor {
        private String id, target = "", search = "";
        private int offset;
        private Path source;
        private Direction front;

        void layout() {
            panel(96, 73); panel(174, 113); panel(292, 125);
            caption("blueprints", 100, 62, 65);
            var ids = TrainTemplates.choices().keySet().stream().filter(key -> !key.contains(":")).toList();
            screen.field(100, 75, 65, label("editor_search"), search, 64, value -> search = value)
                .setHint(label("editor_search"));
            var visibleIds = ids.stream().filter(key -> key.contains(search.strip().toLowerCase(java.util.Locale.ROOT))).toList();
            int start = Math.clamp(offset, 0, Math.max(0, visibleIds.size() - 6));
            for (int i = start; i < Math.min(start + 6, visibleIds.size()); i++) {
                String candidate = visibleIds.get(i);
                screen.button(100, 97 + (i - start) * 18, 65, Component.literal(candidate + ".nbt"),
                    candidate.equals(id) ? AMBER : BRONZE, () -> open(candidate)).describe(Component.literal(candidate + ".nbt"));
            }
            button(100, 207, 65, "editor_filter", BRONZE, () -> { offset = 0; screen.redraw(); });
            arrows(100, 223, start, visibleIds.size(), 6, value -> { offset = value; screen.redraw(); });
            if (source == null) {
                if (!ids.isEmpty()) select(ids.getFirst());
                if (source == null) return;
            }
            screen.caption(Component.literal(id + ".nbt"), 179, 62, 103, AMBER);
            caption("editor_front", 179, 79, 58);
            screen.button(232, 75, 50, direction(front), BRONZE, this::cycle);
            button(179, 96, 103, "editor_replace_nbt", BRONZE, () -> screen.chooseFile(label("import_nbt"), "nbt", null, path -> {
                source = path;
                front = null;
                update();
                screen.redraw();
            }));
            blueprintFee.layout(179, 123, 103, this::update);
            caption("editor_new_id", 179, 194, 103);
            screen.field(179, 207, 103, label("editor_new_id"), target, 64, value -> target = value);
            update();
            button(247, screen.footer(), 50, "back", BRONZE, screen::onClose);
            button(300, screen.footer(), 55, "editor_save_as", BRONZE, () -> save(false));
            button(358, screen.footer(), 65, "editor_overwrite", AMBER, () ->
                confirm(label("editor_replace_confirm", id + ".nbt"), () -> save(true)));
        }

        private void select(String candidate) {
            id = candidate;
            source = TrainTemplates.singleBlueprintDirectory().resolve(candidate + ".nbt");
            front = null;
            target = "";
            blueprintFee.load(BlueprintClaimCosts.find(id));
            update();
        }

        private void open(String candidate) {
            select(candidate);
            screen.message(Component.empty());
        }

        private void cycle() {
            int start = front == null ? -1 : FRONTS.indexOf(front);
            for (int step = 1; step <= FRONTS.size(); step++) {
                var candidate = FRONTS.get((start + step) % FRONTS.size());
                try {
                    TrainTemplates.previewEditableBlueprint(source, id, candidate);
                    front = candidate;
                    break;
                } catch (IOException | RuntimeException invalid) {
                    // Only offer directions that the current blueprint supports.
                }
            }
            update();
            screen.redraw();
        }

        private void update() {
            vehiclePreview = null;
            try {
                var result = TrainTemplates.previewEditableBlueprint(source, id, front);
                front = result.front();
                blueprintFee.definition(id);
                vehiclePreview = result;
                var dimensions = result.dimensions();
                preview = List.of(label("editor_live"), label("editor_dimensions", dimensions.getX(), dimensions.getY(), dimensions.getZ()),
                    label("editor_bogeys", result.template().bogeySpacing()), label("editor_seats", result.seats()),
                    label("editor_front_line", direction(front)), blueprintFee.effective(), label("editor_valid"));
            } catch (IOException | RuntimeException failure) {
                preview = List.of(label("editor_live"), reason(failure));
            }
        }

        private void save(boolean replace) {
            try {
                String output = replace ? id : target.strip();
                var checked = TrainTemplates.previewEditableBlueprint(source, output, front);
                BlueprintClaimCosts.saveBlueprint(source, output, checked.front(), replace,
                    blueprintFee.custom, blueprintFee.item, blueprintFee.count);
                screen.refreshChoices();
                select(output);
                screen.message(label("editor_saved"));
            } catch (IOException | RuntimeException failure) {
                error(failure);
            }
        }
    }

    private Component direction(Direction front) {
        return label(front == null ? "editor_auto" : "editor_dir_" + front.getName());
    }

    private void arrows(int x, int y, int start, int count, int rows, java.util.function.IntConsumer change) {
        screen.button(x, y, 19, Component.literal("‹"), BRONZE, () -> change.accept(Math.max(0, start - rows))).active = start > 0;
        screen.button(x + 22, y, 19, Component.literal("›"), BRONZE,
            () -> change.accept(Math.clamp(start + rows, 0, Math.max(0, count - rows)))).active = start + rows < count;
    }

    private final class PackEditor {
        private StylePackDraft draft;
        private CapturedTemplates.TemporaryEdit temporaryEdit;
        private Path installedSource;
        private int selected, installedOffset, seriesOffset, partsOffset;
        private String newId = "", mode = "";
        private String targetId = "", english = "", chinese = "", nameIds = "", translationId = "";
        private String folder = "heads", blueprintId = "";
        private int partIndex, libraryOffset;
        private Direction front;

        void layout() {
            if (draft == null || mode.equals("open")) {
                packList();
                return;
            }
            panel(96, 73); panel(174, 113); panel(292, 125);
            tree();
            switch (mode) {
                case "part" -> partEditor();
                case "metadata" -> metadata();
                case "required_mods" -> requiredMods();
                case "library" -> library();
                default -> formation();
            }
            var current = current();
            if (mode.equals("required_mods")) preview = List.of();
            else if (current != null) update();
            else preview = List.of(label("editor_live"), label("editor_no_series"));
            button(239, screen.footer(), 43, "back", BRONZE, () -> go("open"));
            button(285, screen.footer(), 57, "editor_export", BRONZE, this::export);
            button(345, screen.footer(), 78, "editor_apply", AMBER, this::apply);
        }

        private void packList() {
            panel(96, 113);
            panel(214, 203);
            caption("editor_installed_packs", 219, 62, 193);
            try {
                Path temporary = TrainTemplates.importedDirectory();
                var paths = new ArrayList<Path>();
                if (Files.isRegularFile(temporary.resolve("pack.json"), LinkOption.NOFOLLOW_LINKS)) paths.add(temporary);
                paths.addAll(StylePackDraft.installed());
                var packIds = new HashMap<Path, String>();
                TrainTemplates.stylePackSources().forEach((id, path) -> packIds.put(path.toAbsolutePath().normalize(), id));
                installedOffset = Math.clamp(installedOffset, 0, Math.max(0, paths.size() - 7));
                for (int i = installedOffset; i < Math.min(paths.size(), installedOffset + 7); i++) {
                    var path = paths.get(i);
                    boolean isTemporary = path.equals(temporary);
                    var file = Component.literal(path.getFileName() + (isTemporary ? "/" : ""));
                    String id = isTemporary ? CapturedTemplates.TEMPORARY_PACK : packIds.get(path.toAbsolutePath().normalize());
                    Component title = id == null ? file : TrainTemplates.packLabel(id);
                    var dependencies = id == null ? Component.empty() : ConfigLabels.packDependencies(id);
                    boolean missing = !dependencies.getSiblings().isEmpty();
                    screen.button(219, 77 + (i - installedOffset) * 18, 193, title, missing ? AMBER : BRONZE,
                        () -> { if (isTemporary) openTemporary(); else open(path); })
                        .describe(missing ? file.copy().append("\n").append(dependencies) : file);
                }
                arrows(219, 208, installedOffset, paths.size(), 7, value -> { installedOffset = value; screen.redraw(); });
            } catch (IOException failure) {
                screen.caption(reason(failure), 219, 78, 193, TEXT);
            }
            caption("editor_new_pack", 101, 62, 103);
            screen.field(101, 78, 103, label("editor_new_id"), newId, 64, value -> newId = value);
            button(101, 99, 103, "editor_new_pack", AMBER, () -> {
                String id = newId.strip();
                if (!StylePackDraft.validId(id) || CapturedTemplates.TEMPORARY_PACK.equals(id)) {
                    screen.message(label("editor_invalid_id"));
                    return;
                }
                load(StylePackDraft.create(id), null, null);
            });
            button(101, 125, 103, "editor_open_zip", BRONZE, () -> screen.chooseFile(label("editor_open_zip"), "zip", null, this::open));
            if (draft != null) button(101, 150, 103, "editor_resume", BRONZE, () -> go(""));
            screen.back(screen::onClose);
        }

        private void open(Path path) {
            try {
                Path absolute = path.toAbsolutePath().normalize();
                Path directory = TrainTemplates.stylePackDirectory().toAbsolutePath().normalize();
                load(StylePackDraft.open(path), directory.equals(absolute.getParent()) ? absolute : null, null);
            }
            catch (IOException | RuntimeException failure) { error(failure); }
        }

        private void openTemporary() {
            try {
                var edit = CapturedTemplates.editTemporary();
                load(edit.draft(), null, edit);
            } catch (IOException | RuntimeException failure) {
                error(failure);
            }
        }

        private void load(StylePackDraft value, Path installedSource, CapturedTemplates.TemporaryEdit temporaryEdit) {
            draft = value;
            this.installedSource = installedSource;
            this.temporaryEdit = temporaryEdit;
            selected = seriesOffset = partsOffset = 0;
            loadFee();
            go("");
        }

        private void tree() {
            String name = draft.translation(screen.game().options.languageCode, "pack." + draft.id() + ".name");
            screen.caption(Component.literal("▾ " + (name.isBlank() ? draft.id() : name)), 100, 62, 65, AMBER);
            var series = draft.series();
            seriesOffset = Math.clamp(seriesOffset, 0, Math.max(0, series.size() - 4));
            for (int i = seriesOffset; i < Math.min(series.size(), seriesOffset + 4); i++) {
                int index = i;
                String id = series.get(i).getAsJsonObject().get("id").getAsString();
                String title = draft.translation(screen.game().options.languageCode, "series." + draft.id() + "." + id);
                String fullId = draft.id() + ":" + id;
                boolean missing = installedSource != null && TrainTemplates.unavailableSeries().contains(fullId);
                screen.button(100, 77 + (i - seriesOffset) * 18, 65, Component.literal(title.isBlank() ? id : title),
                    index == selected ? AMBER : BRONZE, () -> {
                        selected = index;
                        partsOffset = 0;
                        loadFee();
                        go("");
                    }).describe(missing ? label("dependencies") : Component.literal(id));
            }
            arrows(100, 149, seriesOffset, series.size(), 4, value -> { seriesOffset = value; screen.redraw(); });
            button(100, 168, 65, "editor_add_series", AMBER, () -> editMetadata("new"));
            if (current() != null) button(100, 185, 65, "editor_copy_series", BRONZE, () -> editMetadata("copy"));
            button(100, 202, 65, "editor_pack_info", BRONZE, () -> editMetadata("pack"));
            button(297, 62, 115, "pack_description", BRONZE, () -> editMetadata("description"));
            button(100, 219, 65, "editor_library", BRONZE, () -> {
                libraryOffset = 0;
                go("library");
            });
        }

        @javax.annotation.Nullable
        private JsonObject current() {
            return selected >= 0 && selected < draft.series().size() ? draft.series().get(selected).getAsJsonObject() : null;
        }

        private JsonArray carriages(JsonObject current) {
            if (!current.has("carriages")) current.add("carriages", new JsonArray());
            return current.getAsJsonArray("carriages");
        }

        private void formation() {
            var current = current();
            if (current == null) {
                caption("editor_no_series", 179, 65, 104);
                return;
            }
            caption("editor_order", 179, 62, 104);
            button(179, 76, 51, "editor_names", BRONZE, () -> editMetadata("series"));
            button(232, 76, 50, "remove", BRONZE, () -> confirm(label("editor_delete_series", seriesId(current)), () -> {
                draft.series().remove(selected);
                selected = Math.clamp(selected, 0, Math.max(0, draft.series().size() - 1));
                partsOffset = 0;
                loadFee();
                go("");
            }));
            var parts = carriages(current);
            int count = parts.size();
            partsOffset = Math.clamp(partsOffset, 0, Math.max(0, count - 2));
            partRow(parts, "heads", 0, current.get("head"), 96);
            for (int i = partsOffset; i < Math.min(partsOffset + 2, count); i++) {
                partRow(parts, "carriages", i, parts.get(i), 118 + (i - partsOffset) * 35);
            }
            partRow(parts, "tails", 0, current.get("tail"), 190);
            arrows(179, 214, partsOffset, count, 2, value -> { partsOffset = value; screen.redraw(); });
            button(222, 214, 60, "editor_add_car", AMBER, () -> editPart("carriages", count, null));
            button(297, 153, 115, "dependencies", BRONZE, () -> {
                dependencyOffset = 0;
                selectDependency(-1);
                go("required_mods");
            });
            packFee.layout(297, 174, 115, this::update);
        }

        private void partRow(JsonArray parts, String group, int index, JsonElement part, int y) {
            String key = group.equals("heads") ? "formation_head" : group.equals("tails") ? "formation_tail" : "formation_middle";
            String name = StylePackDraft.blueprint(part);
            var title = Component.empty().append(label(key)).append(" · ").append(name.isBlank() ? "—" : name);
            screen.button(179, y, 103, title, BRONZE, () -> editPart(group, index, part)).describe(title);
            if (group.equals("tails") && part != null) {
                screen.button(266, y + 16, 16, Component.literal("×"), BRONZE, () -> {
                    var current = current();
                    if (current == null) return;
                    current.remove("tail");
                    screen.redraw();
                }).describe(label("remove"));
            }
            if (!group.equals("carriages")) return;
            screen.caption(Component.literal(range(part)), 180, y + 19, 47, MUTED);
            screen.button(228, y + 16, 16, Component.literal("↑"), BRONZE, () -> move(index, -1)).active = index > 0;
            screen.button(246, y + 16, 16, Component.literal("↓"), BRONZE,
                () -> move(index, 1)).active = index + 1 < parts.size();
            screen.button(264, y + 16, 18, Component.literal("×"), BRONZE, () -> {
                var current = current();
                if (current == null) return;
                carriages(current).remove(index);
                screen.redraw();
            }).describe(label("remove"));
        }

        private void move(int index, int delta) {
            var current = current();
            if (current == null) return;
            var parts = carriages(current);
            var item = parts.get(index);
            parts.set(index, parts.get(index + delta));
            parts.set(index + delta, item);
            partsOffset = Math.clamp(index + delta, 0, Math.max(0, parts.size() - 2));
            screen.redraw();
        }

        private String min = "1", max = "1";

        private void editPart(String group, int index, JsonElement part) {
            folder = group;
            partIndex = index;
            blueprintId = StylePackDraft.blueprint(part);
            min = value(part, "min", "1");
            max = value(part, "max", "1");
            front = Direction.byName(value(part, "front", ""));
            libraryOffset = 0;
            go("part");
        }

        private void partEditor() {
            caption("editor_blueprint", 179, 62, 103);
            var names = draft.blueprints(folder);
            for (int i = libraryOffset; i < Math.min(libraryOffset + 4, names.size()); i++) {
                String name = names.get(i);
                screen.button(179, 75 + (i - libraryOffset) * 17, 103, Component.literal(name),
                    name.equals(blueprintId) ? AMBER : BRONZE, () -> { blueprintId = name; screen.redraw(); });
            }
            arrows(179, 144, libraryOffset, names.size(), 4, value -> { libraryOffset = value; screen.redraw(); });
            screen.button(225, 144, 57, direction(front), BRONZE, () -> {
                int next = front == null ? 0 : FRONTS.indexOf(front) + 1;
                front = next == FRONTS.size() ? null : FRONTS.get(next);
                screen.redraw();
            });
            if (folder.equals("carriages")) {
                caption("editor_min", 179, 166, 47);
                caption("editor_max", 233, 166, 49);
                screen.field(179, 178, 49, label("editor_min"), min, 2, value -> min = value);
                screen.field(233, 178, 49, label("editor_max"), max, 2, value -> max = value);
            }
            button(179, 214, 49, "cancel", BRONZE, () -> go(""));
            button(232, 214, 50, "apply", AMBER, this::savePart);
        }

        private void savePart() {
            var current = current();
            if (current == null) { go(""); return; }
            if (!draft.hasBlueprint(folder, blueprintId)) { screen.message(label("editor_choose_blueprint")); return; }
            var part = new JsonObject();
            part.addProperty("blueprint", blueprintId);
            if (front != null) part.addProperty("front", front.getName());
            if (folder.equals("carriages")) {
                try {
                    int low = Integer.parseInt(min), high = Integer.parseInt(max);
                    if (low < 0 || high < low || high > StylePackDraft.MAX_CARRIAGES) throw new NumberFormatException();
                    part.addProperty("min", low);
                    part.addProperty("max", high);
                    var parts = carriages(current);
                    if (partIndex == parts.size()) parts.add(part);
                    else parts.set(partIndex, part);
                    partsOffset = Math.clamp(partIndex, 0, Math.max(0, parts.size() - 2));
                } catch (NumberFormatException failure) {
                    screen.message(label("editor_invalid_range", StylePackDraft.MAX_CARRIAGES));
                    return;
                }
            } else current.add(folder.equals("heads") ? "head" : "tail", part);
            go("");
        }


        private int dependencyOffset;
        private int dependencyIndex;
        private String modName = "", modId = "", modUrl = "";

        private List<RequiredMod> dependencies() {
            return RequiredMod.read(current());
        }

        private void selectDependency(int index) {
            dependencyIndex = index;
            var mod = index < 0 ? null : dependencies().get(index);
            modName = mod == null ? "" : mod.name();
            modId = mod == null ? "" : mod.id();
            modUrl = mod == null ? "" : mod.download().toString();
        }

        private void requiredMods() {
            var mods = dependencies();
            if (installedSource != null && (!mods.isEmpty()
                || TrainTemplates.unavailableSeries().contains(draft.id() + ":" + seriesId(current())))) {
                button(297, 62, 115, "dependency_view", BRONZE, () -> screen.game().setScreen(
                    new SeriesDependenciesScreen(screen, draft.id() + ":" + seriesId(current()))));
            }
            for (int i = dependencyOffset; i < Math.min(dependencyOffset + 4, mods.size()); i++) {
                int index = i;
                var mod = mods.get(i);
                screen.button(297, 82 + (i - dependencyOffset) * 18, 115,
                    Component.literal((mod.installed() ? "✓ " : "× ") + mod.name()),
                    i == dependencyIndex ? AMBER : BRONZE, () -> {
                        selectDependency(index);
                        screen.redraw();
                    }).describe(Component.literal(mod.id()));
            }
            arrows(297, 155, dependencyOffset, mods.size(), 4, value -> {
                dependencyOffset = value;
                screen.redraw();
            });
            button(297, 178, 115, "dependency_add", BRONZE, () -> {
                selectDependency(-1);
                screen.redraw();
            });
            if (dependencyIndex >= 0) {
                button(297, 196, 115, "remove", BRONZE, () -> {
                    var updated = new java.util.ArrayList<>(dependencies());
                    updated.remove(dependencyIndex);
                    writeDependencies(updated);
                    selectDependency(-1);
                    screen.redraw();
                });
            }
            field("dependency_name", modName, 64, value -> modName = value);
            field("dependency_id", modId, 100, value -> modId = value);
            field("dependency_url", modUrl, 136, value -> modUrl = value);
            button(179, 210, 49, "cancel", BRONZE, () -> go(""));
            button(233, 210, 49, "apply", AMBER, this::saveDependency);
        }

        private void saveDependency() {
            try {
                var mod = new RequiredMod(modName.strip(), modId.strip(), java.net.URI.create(modUrl.strip()));
                var mods = new java.util.ArrayList<>(dependencies());
                for (int i = 0; i < mods.size(); i++) {
                    if (i != dependencyIndex && mods.get(i).id().equals(mod.id())) {
                        throw new IllegalArgumentException("Duplicate mod ID");
                    }
                }
                if (dependencyIndex < 0) mods.add(mod);
                else mods.set(dependencyIndex, mod);
                writeDependencies(mods);
                selectDependency(-1);
                screen.redraw();
            } catch (IllegalArgumentException invalid) {
                screen.message(label("dependency_invalid"));
            }
        }

        private void writeDependencies(List<RequiredMod> mods) {
            var entries = new JsonArray();
            mods.forEach(mod -> entries.add(mod.json()));
            if (entries.isEmpty()) current().remove("required_mods");
            else current().add("required_mods", entries);
            dependencyOffset = Math.clamp(dependencyOffset, 0, Math.max(0, mods.size() - 4));
        }

        private String metadataType = "";

        private void editMetadata(String type) {
            var current = current();
            if (current == null && (type.equals("series") || type.equals("copy"))) return;
            metadataType = type;
            targetId = "";
            translationId = "";
            String key = type.equals("pack") ? "pack." + draft.id() + ".name"
                : type.equals("description") ? "pack." + draft.id() + ".description"
                : type.equals("series") ? "series." + draft.id() + "." + seriesId(current) : "";
            english = key.isEmpty() ? "" : draft.translation("en_us", key);
            chinese = key.isEmpty() ? "" : draft.translation("zh_cn", key);
            nameIds = String.join(",", draft.nameIds());
            go("metadata");
        }

        private void metadata() {
            boolean packInfo = metadataType.equals("pack");
            if (metadataType.equals("new") || metadataType.equals("copy")) {
                field("editor_new_id", targetId, 61, value -> targetId = value);
            } else if (packInfo) {
                field("editor_name_ids", nameIds, 61, value -> nameIds = value);
                field("editor_translation_id", translationId, 172, value -> translationId = value);
                button(179, 210, 45, "editor_read", BRONZE, () -> {
                    String key = nameKey();
                    english = draft.translation("en_us", key);
                    chinese = draft.translation("zh_cn", key);
                    screen.redraw();
                });
            }
            field(metadataType.equals("description") ? "description_en" : "editor_english", english, 99, value -> english = value);
            field(metadataType.equals("description") ? "description_zh" : "editor_chinese", chinese, 135, value -> chinese = value);
            button(233, 210, 49, "apply", AMBER, this::saveMetadata);
        }

        private void field(String key, String value, int y, Consumer<String> change) {
            caption(key, 179, y, 103);
            screen.field(179, y + 12, 103, label(key), value, 512, change);
        }

        private String nameKey() {
            String id = translationId.strip();
            return id.isEmpty() ? "pack." + draft.id() + ".name" : "train_name." + draft.id() + "." + id;
        }

        private void saveMetadata() {
            String key;
            if (metadataType.equals("description")) {
                key = "pack." + draft.id() + ".description";
            } else if (metadataType.equals("pack")) {
                List<String> ids = Stream.of(nameIds.split(",", -1)).map(String::strip).filter(id -> !id.isEmpty()).toList();
                if (ids.stream().anyMatch(id -> !StylePackDraft.validId(id))
                    || (!translationId.isBlank() && !ids.contains(translationId.strip()))) {
                    screen.message(label("editor_invalid_id"));
                    return;
                }
                draft.nameIds(ids);
                key = nameKey();
            } else {
                var current = current();
                String id;
                if (metadataType.equals("series")) {
                    if (current == null) { go(""); return; }
                    id = seriesId(current);
                } else {
                    boolean copying = metadataType.equals("copy");
                    if (copying && current == null) { go(""); return; }
                    id = targetId.strip();
                    if (!StylePackDraft.validId(id) || draft.series().asList().stream()
                        .anyMatch(entry -> id.equals(entry.getAsJsonObject().get("id").getAsString()))) {
                        screen.message(label("editor_invalid_id"));
                        return;
                    }
                    var entry = copying ? current.deepCopy() : new JsonObject();
                    entry.addProperty("id", id);
                    draft.series().add(entry);
                    selected = draft.series().size() - 1;
                    seriesOffset = Math.max(0, selected - 3);
                    partsOffset = 0;
                    loadFee();
                }
                key = "series." + draft.id() + "." + id;
            }
            draft.translation("en_us", key, english);
            draft.translation("zh_cn", key, chinese);
            go("");
        }

        private void library() {
            caption("editor_library", 179, 62, 103);
            int x = 179;
            for (String role : List.of("heads", "carriages", "tails")) {
                button(x, 75, 33, "editor_" + role, role.equals(folder) ? AMBER : BRONZE, () -> {
                    folder = role;
                    blueprintId = "";
                    libraryOffset = 0;
                    screen.redraw();
                });
                x += 35;
            }
            var names = draft.blueprints(folder);
            libraryOffset = Math.clamp(libraryOffset, 0, Math.max(0, names.size() - 4));
            for (int i = libraryOffset; i < Math.min(libraryOffset + 4, names.size()); i++) {
                var name = names.get(i);
                screen.button(179, 94 + (i - libraryOffset) * 17, 103, Component.literal(name), BRONZE, () -> {
                    blueprintId = name;
                    screen.redraw();
                });
            }
            arrows(179, 163, libraryOffset, names.size(), 4, value -> { libraryOffset = value; screen.redraw(); });
            screen.field(179, 182, 103, label("editor_new_id"), blueprintId, 64, value -> blueprintId = value);
            button(179, 210, 63, "editor_import_nbt", AMBER, this::importPart);
            button(245, 210, 37, "back", BRONZE, () -> go(""));
        }

        private void importPart() {
            String id = blueprintId.strip();
            String role = folder;
            if (!StylePackDraft.validId(id)) { screen.message(label("editor_invalid_id")); return; }
            screen.chooseFile(label("import_nbt"), "nbt", null, path -> {
                Runnable importFile = () -> {
                    try {
                        draft.putBlueprint(role, id, path);
                        screen.message(label("editor_blueprint_loaded"));
                    } catch (IOException | RuntimeException failure) {
                        error(failure);
                    }
                };
                if (draft.hasBlueprint(role, id)) {
                    var references = String.join(", ", draft.references(role, id));
                    confirm(label("editor_replace_part", id, references), importFile);
                } else importFile.run();
            });
        }

        private String seriesId(JsonObject series) { return series.get("id").getAsString(); }

        private void loadFee() {
            var current = current();
            var value = current == null ? null : current.getAsJsonObject("claimCost");
            if (value == null) packFee.load(null);
            else {
                packFee.custom = true;
                packFee.item = value.get("item").getAsString();
                packFee.count = value.get("count").getAsString();
            }
        }

        private JsonObject seriesWithFee(JsonObject series) {
            var entry = series.deepCopy();
            var cost = packFee.definition(seriesId(series));
            if (cost == null) entry.remove("claimCost");
            else entry.add("claimCost", cost);
            return entry;
        }

        private void update() {
            formationPreview = List.of();
            try {
                var current = current();
                if (current == null) return;
                var entry = seriesWithFee(current);
                draft.series().set(selected, entry);
                var result = draft.preview(entry);
                var lines = new java.util.ArrayList<Component>();
                lines.add(label("editor_live"));
                lines.add(label("editor_total", result.formation().stream().mapToInt(TrainSeries.CarriageRange::min).sum(),
                    result.formation().stream().mapToInt(TrainSeries.CarriageRange::max).sum()));
                var formation = result.formation();
                int first = Math.min(partsOffset + 1, formation.size());
                var quantities = new java.util.ArrayList<String>();
                quantities.add("1");
                lines.add(Component.literal("▸ " + formation.getFirst().blueprint().name()));
                for (int i = first; i < Math.min(first + 2, formation.size()); i++) {
                    var part = formation.get(i);
                    quantities.add(part.min() == part.max() ? Integer.toString(part.max()) : part.min() + "–" + part.max());
                    lines.add(Component.literal((part.tail() ? "■ " : "→ ") + part.blueprint().name()
                        + " ×" + part.min() + "–" + part.max()));
                }
                lines.add(label("editor_valid"));
                lines.add(packFee.effective());
                preview = lines;
                formationPreview = quantities;
            } catch (IOException | RuntimeException failure) {
                preview = List.of(label("editor_live"), reason(failure));
            }
        }

        private void export() {
            screen.chooseFile(label("editor_export"), "zip", Path.of(draft.id() + ".zip"), path -> {
                var target = path.getFileName().toString().endsWith(".zip") ? path
                    : path.resolveSibling(path.getFileName() + ".zip");
                try {
                    if (target.toAbsolutePath().getParent().toRealPath().equals(TrainTemplates.stylePackDirectory().toRealPath())) {
                        screen.message(label("editor_export_outside"));
                        return;
                    }
                } catch (IOException ignored) {
                    // The save dialog can target a directory that does not exist yet.
                }
                write(target, false);
            });
        }

        private void apply() {
            if (temporaryEdit != null) {
                confirm(label("editor_replace_confirm", TrainTemplates.packLabel(CapturedTemplates.TEMPORARY_PACK)), () -> {
                    try {
                        saveSelectedFee();
                        temporaryEdit.save();
                        screen.refreshChoices();
                        screen.message(label("editor_applied"));
                    } catch (IOException | RuntimeException failure) {
                        error(failure);
                    }
                });
                return;
            }
            if (CapturedTemplates.TEMPORARY_PACK.equals(draft.id())) {
                screen.message(label("editor_invalid_id"));
                return;
            }
            try { write(draft.installedTarget(), true); }
            catch (IOException | RuntimeException failure) { error(failure); }
        }

        private void saveSelectedFee() {
            var current = current();
            if (current != null) draft.series().set(selected, seriesWithFee(current));
        }

        private void write(Path path, boolean install) {
            boolean exists = Files.exists(path, LinkOption.NOFOLLOW_LINKS);
            Runnable save = () -> {
                try {
                    saveSelectedFee();
                    if (installedSource != null && Files.isRegularFile(installedSource, LinkOption.NOFOLLOW_LINKS)) {
                        draft.refreshStationNames(installedSource);
                    }
                    draft.write(path, exists, install);
                    if (install) {
                        installedSource = path.toAbsolutePath().normalize();
                        screen.refreshChoices();
                    }
                    screen.message(label(install ? "editor_applied" : "editor_exported"));
                } catch (IOException | RuntimeException failure) { error(failure); }
            };
            if (exists) confirm(label("editor_replace_confirm", path.getFileName().toString()), save);
            else save.run();
        }

        private void go(String next) {
            mode = next;
            screen.message(Component.empty());
        }
    }

    private static String value(JsonElement part, String key, String fallback) {
        if (part == null || !part.isJsonObject() || !part.getAsJsonObject().has(key)) return fallback;
        return part.getAsJsonObject().get(key).getAsString();
    }

    private static String range(JsonElement part) {
        return value(part, "min", "1") + "–" + value(part, "max", "1");
    }
}
