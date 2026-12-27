package com.xkmxz.skyrail_on_call.client.screen;

import static com.xkmxz.skyrail_on_call.client.screen.ClaimGui.*;
import static com.xkmxz.skyrail_on_call.client.screen.ConfigLabels.label;

import com.xkmxz.skyrail_on_call.config.TrainGeneration;
import com.xkmxz.skyrail_on_call.train.template.TemplateValidationException;
import com.xkmxz.skyrail_on_call.train.template.TrainSeries;
import com.xkmxz.skyrail_on_call.train.template.TrainTemplates;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.minecraft.Util;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;

final class ConfigAssets {
    private final ModConfigScreen screen;
    private boolean zip = true;
    private int offset;
    private String pack;
    private Path pending;
    private String templateId;
    private Direction front;
    private TrainTemplates.Preview blueprint;
    private Map<String, TrainSeries> archive = Map.of();

    ConfigAssets(ModConfigScreen screen) { this.screen = screen; }

    void render() {
        int x = screen.left(), y = screen.body(), w = screen.right() - x;
        if (!screen.editable()) {
            screen.caption(label("server_hint"), x, y, w, MUTED);
            return;
        }
        if (pending != null) {
            importPage(x, y, w);
            return;
        }
        screen.button(x, y, w / 2 - 3, label("packs"), zip ? AMBER : METAL, () -> tab(true));
        screen.button(x + w / 2 + 2, y, w / 2 - 2, label("blueprints"), zip ? METAL : AMBER, () -> tab(false));
        List<String> ids = new ArrayList<>();
        for (String id : screen.choices().keySet()) {
            String owner = TrainGeneration.packOf(id);
            if (!zip && owner.isEmpty() || zip && pack != null && pack.equals(owner)) ids.add(id);
            else if (zip && pack == null && !owner.isEmpty() && !ids.contains(owner)) ids.add(owner);
        }
        int count = Math.max(1, (screen.footer() - y - 68) / 20);
        offset = Math.clamp(offset, 0, Math.max(0, ids.size() - count));
        for (int i = offset; i < Math.min(ids.size(), offset + count); i++) {
            String id = ids.get(i);
            if (zip && pack == null) {
                screen.button(x, y + 24 + (i - offset) * 20, w, TrainTemplates.packLabel(id), BRONZE, () -> {
                    pack = id;
                    offset = 0;
                    screen.redraw();
                });
            } else {
                Component name = TrainTemplates.groupLabel(id, screen.choices().get(id));
                screen.button(x, y + 24 + (i - offset) * 20, w, name, WELL, () -> inspect(id, name));
            }
        }
        int bar = screen.footer() - 21;
        screen.caption(label(zip ? "drop_zip" : "drop_nbt"), x, bar - 14, w, MUTED);
        screen.button(x, bar, Math.min(118, w - 95), label("open_folder"), AMBER,
            () -> Util.getPlatform().openFile((zip ? TrainTemplates.stylePackDirectory() : TrainTemplates.importedDirectory()).toFile()));
        if (pack != null) screen.button(x + Math.min(122, w - 92), bar, 45, label("back"), METAL, () -> tab(true));
        screen.button(x + w - 40, bar, 18, Component.literal("▲"), METAL, () -> {
            offset--;
            screen.redraw();
        }).active = offset > 0;
        screen.button(x + w - 19, bar, 18, Component.literal("▼"), METAL, () -> {
            offset++;
            screen.redraw();
        }).active = offset + count < ids.size();
    }

    private void inspect(String id, Component name) {
        TrainSeries result = TrainTemplates.selection(id);
        if (result != null) {
            screen.game().setScreen(new ConfirmScreen(accepted -> screen.game().setScreen(screen), name,
                Component.literal(id).append("\n").append(result.preview()), label("back"), label("close")));
        }
    }

    private void tab(boolean zip) {
        this.zip = zip;
        pack = null;
        offset = 0;
        screen.redraw();
    }

    void drop(List<Path> files) {
        if (files.size() != 1) {
            screen.message(label("one_file"));
            return;
        }
        pending = files.getFirst();
        String filename = pending.getFileName().toString();
        String lower = filename.toLowerCase(Locale.ROOT);
        templateId = lower.endsWith(".nbt") ? filename.substring(0, filename.length() - 4) : null;
        front = null;
        blueprint = null;
        archive = Map.of();
        try {
            if (lower.endsWith(".zip")) {
                archive = TrainTemplates.previewPack(pending);
            } else if (templateId == null) {
                throw new IOException();
            }
            screen.message(Component.empty());
        } catch (IOException | RuntimeException error) {
            pending = null;
            screen.message(label("invalid_asset"));
        }
    }

    private void importPage(int x, int y, int w) {
        screen.caption(Component.literal(pending.getFileName().toString()), x, y, w, AMBER);
        if (templateId == null) {
            screen.caption(label("validated_zip", archive.size()), x, y + 20, w, TEXT);
            int count = Math.max(1, (screen.footer() - y - 49) / 16);
            int index = 0;
            for (var entry : archive.entrySet()) {
                if (index >= count) break;
                screen.button(x, y + 36 + index * 19, w, Component.literal(entry.getKey()), WELL,
                    () -> screen.game().setScreen(new ConfirmScreen(result -> screen.game().setScreen(screen),
                        entry.getValue().label(), entry.getValue().preview(), label("back"), label("close"))));
                index++;
            }
        } else {
            screen.caption(label("template_id"), x, y + 20, w, MUTED);
            screen.field(x, y + 31, w, label("template_id"), templateId, 64, value -> {
                templateId = value;
                blueprint = null;
            });
            int step = w / 5;
            Direction[] directions = {null, Direction.NORTH, Direction.SOUTH, Direction.WEST, Direction.EAST};
            for (int i = 0; i < directions.length; i++) {
                Direction dir = directions[i];
                screen.button(x + i * step, y + 55, step - 2, direction(dir), dir == front ? AMBER : METAL, () -> {
                    front = dir;
                    blueprint = null;
                    screen.redraw();
                });
            }
            screen.button(x, y + 79, Math.min(120, w), label("validate"), METAL, this::validate);
            if (blueprint != null) {
                screen.caption(label("validated_nbt", direction(blueprint.front()), blueprint.template().bogeySpacing(),
                    blueprint.dimensions().getX(), blueprint.dimensions().getY(), blueprint.dimensions().getZ(), blueprint.seats()),
                    x, y + 104, w, GREEN);
                screen.caption(Component.literal("imported/" + templateId + ".nbt"), x, y + 121, w, MUTED);
            }
        }
        screen.button(screen.right() - 117, screen.footer(), 55, label("cancel"), METAL, () -> {
            pending = null;
            screen.message(Component.empty());
        });
        screen.button(screen.right() - 58, screen.footer(), 58, label("import"), AMBER, this::commit);
    }

    private static Component direction(Direction direction) {
        return direction == null ? label("auto") : Component.translatable("skyrail_on_call.template.direction." + direction.getName());
    }

    private boolean validate() {
        try {
            if (!TrainTemplates.validId(templateId) || TrainTemplates.DEFAULT_ID.equals(templateId)) {
                screen.message(Component.translatable("skyrail_on_call.template.error.filename"));
                return false;
            }
            blueprint = TrainTemplates.previewBlueprint(pending, templateId, front);
            screen.message(Component.empty());
            return true;
        } catch (TemplateValidationException invalid) {
            screen.message(invalid.reason());
        } catch (IOException | RuntimeException invalid) {
            screen.message(label("invalid_asset"));
        }
        return false;
    }

    private void commit() {
        if (!screen.editable() || pending == null) return;
        if (templateId != null && blueprint == null) {
            validate();
            return;
        }
        try {
            if (templateId == null) TrainTemplates.installPack(pending);
            else TrainTemplates.importNewBlueprint(pending, templateId, front);
            boolean wasZip = templateId == null;
            pending = null;
            screen.refreshChoices();
            screen.message(label(wasZip ? "pack_restart" : "imported"));
        } catch (TemplateValidationException invalid) {
            screen.message(invalid.reason());
        } catch (IOException | RuntimeException error) {
            screen.message(label("import_failed"));
        }
    }
}
