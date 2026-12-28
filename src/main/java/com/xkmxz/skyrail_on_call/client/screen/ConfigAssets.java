package com.xkmxz.skyrail_on_call.client.screen;

import static com.xkmxz.skyrail_on_call.client.screen.ClaimGui.*;
import static com.xkmxz.skyrail_on_call.client.screen.ConfigLabels.label;

import com.xkmxz.skyrail_on_call.config.TrainGeneration;
import com.xkmxz.skyrail_on_call.train.state.ClaimCost;
import com.xkmxz.skyrail_on_call.train.template.BlueprintClaimCosts;
import com.xkmxz.skyrail_on_call.train.template.TemplateValidationException;
import com.xkmxz.skyrail_on_call.train.template.TrainSeries;
import com.xkmxz.skyrail_on_call.train.template.TrainTemplates;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.minecraft.Util;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;

final class ConfigAssets {
    private final ModConfigScreen screen;
    private boolean zip = true;
    private boolean directionsOpen;
    private int offset;
    private String pack;
    private String inspected;
    private boolean editingCost;
    private boolean customCost;
    private String costItem;
    private String costCount;
    private Path pending;
    private String templateId;
    private Direction front;
    private TrainTemplates.Preview blueprint;
    private Map<String, TrainSeries> archive = Map.of();
    private Component validation = Component.empty();
    private ClaimGui.MetalButton confirm;
    private ClaimGui.MetalButton directionButton;

    ConfigAssets(ModConfigScreen screen) { this.screen = screen; }

    void render() {
        if (!screen.editable()) {
            screen.heading(label("assets"), label("readonly_hint"));
            screen.notice(73, label("unavailable_values"), label("server_hint"));
            screen.back(screen::onClose);
            return;
        }
        if (pending != null && templateId != null) {
            blueprintImport();
        } else if (inspected != null) {
            TrainSeries series = pending == null ? TrainTemplates.selection(inspected) : archive.get(inspected);
            if (series != null) {
                if (editingCost) costEditor();
                else formation(series);
                return;
            }
            inspected = null;
            listing();
        } else {
            listing();
        }
    }

    private void listing() {
        boolean importing = pending != null;
        screen.heading(label("assets"), importing ? label("validated_zip", archive.size())
            : label(zip ? "packs_hint" : "blueprints_hint"));
        screen.button(96, 72, 57, label("packs"), zip ? AMBER : METAL, () -> tab(true));
        screen.button(156, 72, 76, label("blueprints"), zip ? METAL : AMBER, () -> tab(false));
        List<String> ids;
        if (importing) ids = List.copyOf(archive.keySet());
        else if (!zip) ids = screen.choices().keySet().stream().filter(id -> !id.contains(":")).toList();
        else if (pack != null) ids = java.util.stream.Stream.concat(screen.choices().keySet().stream(),
            TrainTemplates.unavailableSeries().stream()).filter(id -> TrainGeneration.packOf(id).equals(pack)).toList();
        else ids = TrainTemplates.stylePackSources().keySet().stream().sorted().toList();

        int count = 3;
        offset = Math.clamp(offset, 0, Math.max(0, ids.size() - count));
        int end = Math.min(offset + count, ids.size());
        for (int i = offset; i < end; i++) {
            String id = ids.get(i);
            int y = 93 + (i - offset) * 27;
            boolean packRow = zip && pack == null && !importing;
            Component title = packRow ? TrainTemplates.packLabel(id) : importing ? archive.get(id).label()
                : TrainTemplates.groupLabel(id, screen.choices().get(id));
            screen.row(96, y, 321, 25, 0xFF302D26);
            screen.caption(title, 103, y + 3, 219, TEXT);
            Component detail = packRow ? label("pack_file",
                id.equals(com.xkmxz.skyrail_on_call.train.template.CapturedTemplates.TEMPORARY_PACK) ? "imported/" : id + ".zip", screen.choices().keySet().stream()
                .filter(key -> TrainGeneration.packOf(key).equals(id)).count())
                : Component.literal(zip ? id : id + ".nbt");
            screen.caption(detail, 103, y + 15, 219, MUTED);
            var dependencies = packRow ? ConfigLabels.packDependencies(id) : Component.empty();
            boolean unavailable = !importing && TrainTemplates.unavailableSeries().contains(id);
            if (unavailable) {
                screen.button(330, y + 5, 80, label("dependencies"), AMBER,
                    () -> screen.game().setScreen(new SeriesDependenciesScreen(screen, id)));
                continue;
            }
            var view = screen.button(330, y + 5, 80, label(zip ? "view_formation" : "view_blueprint"), BRONZE, () -> {
                if (packRow) {
                    pack = id;
                    offset = 0;
                } else inspected = id;
                screen.redraw();
            });
            if (!dependencies.getSiblings().isEmpty()) view.describe(dependencies);
        }
        int bar = 100 + 27 * Math.max(1, end - offset);
        if (!importing) {
            screen.button(96, bar, 64, label(zip ? "import_zip" : "import_nbt"), AMBER, this::chooseFile);
            screen.button(164, bar, 65, label("open_folder"), METAL, () ->
                Util.getPlatform().openFile((zip ? TrainTemplates.stylePackDirectory() : TrainTemplates.singleBlueprintDirectory()).toFile()));
        }
        if (offset > 0 || end < ids.size()) {
            screen.button(379, bar, 17, Component.literal("▲"), BRONZE, () -> scroll(-1)).active = offset > 0;
            screen.button(400, bar, 17, Component.literal("▼"), BRONZE, () -> scroll(1)).active = end < ids.size();
        }
        if (importing) {
            importActions();
        } else {
            String description = pack == null ? "" : TrainTemplates.packDescription(pack, screen.game().options.languageCode);
            if (description.isBlank()) {
                screen.notice(195, label(zip ? "packs_notice" : "nbt_notice"), label(zip ? "packs_existing" : "drop_nbt"));
            } else {
                var text = Component.literal(description);
                screen.button(96, 195, 321, label("pack_description"), BRONZE,
                    () -> screen.game().setScreen(new net.minecraft.client.gui.screens.AlertScreen(
                        () -> screen.game().setScreen(screen), TrainTemplates.packLabel(pack), text))).describe(text);
            }
            screen.footerNote(label(zip ? "drop_zip" : "assets_nbt_path"));
            screen.back(pack == null ? screen::onClose : () -> tab(true));
        }
    }

    private void formation(TrainSeries series) {
        if (!TrainTemplates.requiredMods(inspected).isEmpty()) {
            screen.button(337, 72, 80, label("dependencies"), BRONZE,
                () -> screen.game().setScreen(new SeriesDependenciesScreen(screen, inspected)));
        }
        var parts = series.formation();
        var middle = parts.stream().skip(1).filter(part -> !part.tail()).toList();
        var tail = parts.stream().filter(TrainSeries.CarriageRange::tail).findFirst();
        screen.heading(series.label(), label(zip || pending != null ? "formation_id" : "blueprint_file",
            zip || pending != null ? inspected : inspected + ".nbt"));
        partCard(96, label("formation_head"), Component.literal(parts.getFirst().blueprint().name()),
            Component.literal(parts.getFirst().blueprint().name()));
        if (inspected.contains(":")) {
            screen.caption(Component.literal("→"), 193, 99, 11, AMBER);
            screen.caption(Component.literal("→"), 303, 99, 11, AMBER);
            var detail = Component.empty();
            for (var part : middle) {
                if (!detail.getSiblings().isEmpty()) detail.append(" → ");
                detail.append(part.blueprint().name() + " ×" + range(part.min(), part.max()));
            }
            partCard(206, label("formation_middle"), label("carriage_count", range(
                middle.stream().mapToInt(TrainSeries.CarriageRange::min).sum(),
                middle.stream().mapToInt(TrainSeries.CarriageRange::max).sum())), detail);
            var tailName = tail.map(part -> Component.literal(part.blueprint().name()));
            partCard(316, label("formation_tail"), tailName.isPresent() ? tailName.get() : label("formation_no_tail"),
                tailName.isPresent() ? tailName.get() : label("formation_no_tail"));
        }
        screen.row(96, 136, 321, 25, 0xFF302D26);
        screen.caption(series.preview(), 103, 145, 306, TEXT);
        screen.row(96, 165, 321, 25, 0xFF302D26);
        screen.caption(label("formation_validation"), 103, 168, 306, TEXT);
        screen.caption(label("formation_validation_hint"), 103, 179, 306, MUTED);
        boolean standalone = !inspected.contains(":");
        var override = standalone ? BlueprintClaimCosts.find(inspected) : series.claimCost();
        var cost = override == null ? ClaimCost.configuredDefault() : override;
        screen.notice(201, label(override == null ? "claim_cost" : "series_claim_cost"),
            label("claim_fee", cost.count(), cost.item().getDescription()));
        if (standalone) {
            screen.button(314, 209, 96, label("edit_blueprint_cost"), BRONZE, () -> {
                editingCost = true;
                customCost = override != null;
                costItem = BuiltInRegistries.ITEM.getKey(cost.item()).toString();
                costCount = Integer.toString(cost.count());
                screen.message(Component.empty());
            });
        }
        screen.footerNote(label(inspected.contains(":") ? "assets_zip_path" : "assets_nbt_path"));
        screen.back(() -> { inspected = null; screen.redraw(); });
    }

    private void costEditor() {
        screen.heading(label("edit_blueprint_cost"), Component.literal(inspected + ".nbt"));
        screen.button(96, 75, 110, label("use_default_cost"), customCost ? METAL : AMBER, () -> {
            customCost = false;
            screen.redraw();
        });
        screen.button(210, 75, 110, label("custom_cost"), customCost ? AMBER : METAL, () -> {
            customCost = true;
            screen.redraw();
        });
        if (customCost) {
            infoRow(101, label("cost_item"), label("cost_item_hint"));
            screen.itemPicker(287, 110, 119, costItem, value -> costItem = value);
            infoRow(140, label("cost_count"), label("cost_count_unit"));
            screen.field(287, 149, 119, label("cost_count"), costCount, 10, value -> costCount = value);
        } else {
            var cost = ClaimCost.configuredDefault();
            screen.notice(101, label("claim_cost"), label("claim_fee", cost.count(), cost.item().getDescription()));
        }
        screen.footerNote(Component.literal("train_templates/blueprint_claim_costs.json"));
        screen.button(326, screen.footer(), 46, label("cancel"), METAL, () -> {
            editingCost = false;
            screen.message(Component.empty());
        });
        screen.button(375, screen.footer(), 47, label("save"), AMBER, this::saveCost);
    }

    private void saveCost() {
        if (!screen.editable() || !editingCost) return;
        try {
            BlueprintClaimCosts.save(inspected, customCost, costItem, costCount);
            editingCost = false;
            screen.message(label("blueprint_cost_saved"));
        } catch (TemplateValidationException invalid) {
            screen.message(invalid.reason());
        } catch (IOException | RuntimeException invalid) {
            screen.message(label("blueprint_cost_save_failed"));
        }
    }

    private void partCard(int x, Component title, Component detail, Component tooltip) {
        screen.card(x, 84, 95, 45, title, () -> {}).describe(tooltip);
        screen.caption(title, x + 6, 90, 83, AMBER);
        screen.caption(detail, x + 6, 109, 83, TEXT);
    }

    private void scroll(int step) {
        offset += step;
        screen.redraw();
    }

    private void tab(boolean zip) {
        this.zip = zip;
        editingCost = false;
        pack = null;
        pending = null;
        inspected = null;
        offset = 0;
        screen.redraw();
    }

    private void chooseFile() {
        screen.chooseFile(label(zip ? "import_zip" : "import_nbt"), zip ? "zip" : "nbt", null,
            path -> drop(List.of(path)));
    }

    void drop(List<Path> files) {
        if (files.size() != 1) {
            screen.message(label("one_file"));
            return;
        }
        editingCost = false;
        pending = files.getFirst();
        String filename = pending.getFileName().toString();
        String lower = filename.toLowerCase(Locale.ROOT);
        templateId = lower.endsWith(".nbt") ? filename.substring(0, filename.length() - 4) : null;
        front = null;
        blueprint = null;
        archive = Map.of();
        inspected = null;
        pack = null;
        offset = 0;
        directionsOpen = false;
        confirm = null;
        try {
            if (lower.endsWith(".zip")) {
                zip = true;
                archive = TrainTemplates.previewPack(pending);
            } else if (templateId != null) {
                zip = false;
                validate();
            } else throw new IOException();
            screen.message(Component.empty());
        } catch (TemplateValidationException invalid) {
            pending = null;
            screen.message(invalid.reason());
        } catch (IOException | RuntimeException error) {
            pending = null;
            screen.message(label("invalid_asset"));
        }
    }

    private void blueprintImport() {
        screen.heading(label("import_nbt_title"), Component.literal(pending.getFileName().toString()));
        infoRow(74, label("template_id"), label("template_id_hint"));
        screen.field(294, 82, 90, label("template_id"), templateId, 64, value -> {
            templateId = value;
            validate();
            directionButton.setMessage(direction(shownDirection()).append(" ▾"));
        });
        infoRow(112, label("front"), label("front_hint"));
        directionButton = screen.button(294, 121, 90, direction(shownDirection()).append(" ▾"), BRONZE, () -> {
            directionsOpen = !directionsOpen;
            screen.redraw();
        });
        infoRow(151, label("bogey_validation"), Component.empty());
        screen.row(96, 196, 321, 31, 0xFF322B20);
        screen.row(96, 196, 2, 31, AMBER);
        screen.caption(label("save_location"), 103, 200, 306, AMBER);
        if (directionsOpen) {
            Direction[] options = {null, Direction.NORTH, Direction.SOUTH, Direction.WEST, Direction.EAST};
            for (int i = 0; i < options.length; i++) {
                Direction option = options[i];
                screen.button(294, 137 + i * 15, 90, direction(option), option == front ? AMBER : BRONZE, () -> {
                    front = option;
                    directionsOpen = false;
                    validate();
                    screen.redraw();
                });
            }
        }
        importActions();
    }

    private Direction shownDirection() {
        return front == null && blueprint != null ? blueprint.front() : front;
    }

    private void infoRow(int y, Component title, Component detail) {
        screen.row(96, y, 321, 33, 0xFF302D26);
        screen.caption(title, 102, y + 5, 180, TEXT);
        screen.caption(detail, 102, y + 19, 180, MUTED);
    }

    private void importActions() {
        screen.button(326, screen.footer(), 46, label("cancel"), METAL, () -> tab(zip));
        confirm = screen.button(375, screen.footer(), 47, label("confirm_import"), AMBER, this::commit);
        confirm.active = templateId == null || blueprint != null;
    }

    private static net.minecraft.network.chat.MutableComponent direction(Direction direction) {
        return direction == null ? label("auto").copy() : Component.translatable("skyrail_on_call.template.direction." + direction.getName());
    }

    private void validate() {
        blueprint = null;
        try {
            if (!TrainTemplates.validId(templateId) || TrainTemplates.DEFAULT_ID.equals(templateId)) {
                validation = Component.translatable("skyrail_on_call.template.error.filename");
            } else if (Files.exists(TrainTemplates.singleBlueprintDirectory().resolve(templateId + ".nbt"))) {
                validation = label("duplicate_blueprint");
            } else {
                blueprint = TrainTemplates.previewBlueprint(pending, templateId, front);
                validation = label("bogey_spacing", blueprint.template().bogeySpacing());
            }
        } catch (TemplateValidationException invalid) {
            validation = invalid.reason();
        } catch (IOException | RuntimeException invalid) {
            validation = label("invalid_asset");
        }
        if (confirm != null) confirm.active = blueprint != null;
    }

    void renderValidation(GuiGraphics graphics, Font font) {
        if (!screen.editable() || pending == null || templateId == null) return;
        int tint = blueprint == null ? AMBER : GREEN;
        text(graphics, font, validation, 102, 170, 186, tint);
        graphics.fill(294, 160, 384, 175, 0xFF403C33);
        text(graphics, font, label(blueprint == null ? "validation_failed" : "validation_passed"), 301, 164, 76, tint);
        text(graphics, font, Component.literal("train_templates/imported/" + templateId + ".nbt"), 103, 213, 306, TEXT);
    }

    private void commit() {
        if (!screen.editable() || pending == null || templateId != null && blueprint == null) return;
        try {
            if (templateId == null) TrainTemplates.installPack(pending);
            else TrainTemplates.importNewBlueprint(pending, templateId, front);
            boolean wasZip = templateId == null;
            pending = null;
            offset = 0;
            screen.refreshChoices();
            screen.message(label(wasZip ? "pack_restart" : "imported"));
        } catch (TemplateValidationException invalid) {
            screen.message(invalid.reason());
        } catch (IOException | RuntimeException error) {
            if (templateId != null) validate();
            screen.message(label("import_failed"));
        }
    }

    private static String range(int min, int max) {
        return min == max ? Integer.toString(min) : min + "–" + max;
    }
}
