package com.xkmxz.skyrail_on_call.client.screen;

import static com.xkmxz.skyrail_on_call.client.screen.ConfigScreen.*;
import static com.xkmxz.skyrail_on_call.client.screen.ConfigLabels.label;
import static com.xkmxz.skyrail_on_call.client.screen.ConfigScreen.RULE;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import com.mojang.logging.LogUtils;
import com.xkmxz.skyrail_on_call.train.template.StationNameGroup;
import com.xkmxz.skyrail_on_call.train.template.StationNameGroup.StationName;
import com.xkmxz.skyrail_on_call.train.template.TrainTemplates;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.chat.Component;

final class ConfigStationNames {
    private static final int GROUP_X = 96;
    private static final int GROUP_WIDTH = 96;
    private static final int NAME_X = 206;
    private static final int NAME_WIDTH = 211;
    private static final int GROUP_ROWS = 6;
    private static final int LIST_TOP = 105;
    private static final int SELECTED = 0xFF4B3923;
    private final ModConfigScreen screen;
    private final Map<String, StationNameGroup> saved = new LinkedHashMap<>();
    private final Map<String, StationNameGroup> changes = new LinkedHashMap<>();
    private List<String> visibleGroups = List.of();
    private List<StationName> visibleNames = List.of();
    private boolean unreadable;
    private String query = "";
    private String groupId;
    private StationName selected;
    private int groupOffset;
    private int nameOffset;
    private boolean editing;
    private boolean adding;
    private int mode;
    private String draft = "";
    private String color = "";
    private boolean bold;
    private boolean italic;
    private StationName draftName;
    private Component preview = Component.empty();
    private net.minecraft.client.gui.components.EditBox searchBox;

    ConfigStationNames(ModConfigScreen screen) {
        this.screen = screen;
    }

    private RegistryAccess registries() {
        //noinspection resource
        var level = screen.game().level;
        return level == null ? RegistryAccess.EMPTY : level.registryAccess();
    }

    void refresh() {
        editing = false;
        try {
            var current = TrainTemplates.stationNameGroups();
            saved.keySet().removeIf(id -> !current.containsKey(id) && !changes.containsKey(id));
            current.forEach((id, group) -> {
                if (!changes.containsKey(id)) saved.put(id, group);
            });
            unreadable = false;
        } catch (IOException | RuntimeException failure) {
            LogUtils.getLogger().warn("Could not open station name groups", failure);
            unreadable = true;
        }
    }

    void render() {
        if (!screen.editable() || unreadable) {
            screen.heading(label("station_names_title"), label(screen.editable() ? "station_names_error" : "readonly_hint"));
            if (!screen.editable()) screen.notice(73, label("unavailable_values"), label("server_hint"));
            screen.back(screen::onClose);
            return;
        }
        updateFilter();
        if (editing) {
            editor();
            return;
        }
        screen.caption(label("station_names_title"), GROUP_X, 37, 317, TEXT);
        searchBox = screen.field(GROUP_X, 53, 321, label("station_names_search"), query, 128, value -> {});
        searchBox.setHint(label("station_names_search"));
        searchBox.setResponder(this::search);
        screen.row(199, 75, 1, 158, RULE);
        screen.caption(label("station_names_groups"), GROUP_X, 76, GROUP_WIDTH, AMBER);
        renderGroups();
        if (groupId == null) {
            screen.caption(label("station_names_no_results"), NAME_X, 78, NAME_WIDTH, MUTED);
        } else {
            renderNames(groupId, group(groupId));
        }
        screen.footerNote(label("station_names_footer"));
        screen.actions(label("save"), this::save, !changes.isEmpty());
    }

    private void search(String value) {
        int cursor = searchBox.getCursorPosition();
        query = value;
        groupOffset = nameOffset = 0;
        screen.redraw();
        searchBox.setCursorPosition(cursor);
        screen.setFocused(searchBox);
        searchBox.setFocused(true);
    }

    private void updateFilter() {
        String filter = query.strip().toLowerCase(Locale.ROOT);
        visibleGroups = saved.keySet().stream()
            .filter(id -> matchesGroup(id, filter) || group(id).names().stream().anyMatch(name -> name.matches(filter)))
            .sorted(Comparator.comparing(String::isEmpty))
            .toList();
        if (groupId == null || !visibleGroups.contains(groupId)) {
            groupId = visibleGroups.isEmpty() ? null : visibleGroups.getFirst();
            nameOffset = 0;
            selected = null;
        }
        if (groupId == null) {
            visibleNames = List.of();
        } else {
            var names = group(groupId).names();
            visibleNames = matchesGroup(groupId, filter) ? names
                : names.stream().filter(name -> name.matches(filter)).toList();
        }
        if (selected == null || !visibleNames.contains(selected)) {
            selected = groupId == null || visibleNames.isEmpty() ? null : visibleNames.getFirst();
        }
        groupOffset = Math.clamp(groupOffset, 0, Math.max(0, visibleGroups.size() - GROUP_ROWS));
        nameOffset = Math.clamp(nameOffset, 0, Math.max(0, visibleNames.size() - 6));
    }

    private void renderGroups() {
        for (int i = groupOffset; i < Math.min(visibleGroups.size(), groupOffset + GROUP_ROWS); i++) {
            String id = visibleGroups.get(i);
            Component title = title(id);
            int y = 88 + (i - groupOffset) * 23;
            screen.card(GROUP_X, y, GROUP_WIDTH, 21, title, () -> {
                groupId = id;
                selected = null;
                nameOffset = 0;
                screen.message(Component.empty());
            });
            boolean active = id.equals(groupId);
            if (active) highlight(GROUP_X, y, GROUP_WIDTH, 21);
            screen.caption(title, GROUP_X + 5, y + 2, GROUP_WIDTH - 24, active ? AMBER : TEXT);
            Component source = id.isEmpty() ? label("station_names_ungrouped") : Component.literal(id);
            screen.caption(source, GROUP_X + 5, y + 11, GROUP_WIDTH - 9, MUTED);
            screen.caption(Component.literal(Integer.toString(group(id).names().size())), GROUP_X + 74, y + 2, 20, MUTED);
        }
        if (visibleGroups.size() > GROUP_ROWS) arrows(GROUP_X, 227, true);
    }

    private void renderNames(String id, StationNameGroup group) {
        screen.caption(title(id), NAME_X, 77, 129, TEXT);
        screen.button(340, 74, 77, label(group.enabled() ? "station_names_on" : "station_names_off"),
            group.enabled() ? BRONZE : METAL, () -> {
                change(id, new StationNameGroup(!group.enabled(), group.names()));
                screen.message(Component.empty());
            });
        screen.caption(label("name_preview_column"), NAME_X + 5, 93, NAME_WIDTH - 10, MUTED);
        screen.row(NAME_X, 102, NAME_WIDTH, 1, RULE);
        if (visibleNames.isEmpty()) {
            screen.caption(label(group.names().isEmpty() ? "station_names_empty" : "station_names_no_results"),
                NAME_X + 5, LIST_TOP + 4, NAME_WIDTH - 10, MUTED);
        }
        for (int i = nameOffset; i < Math.min(visibleNames.size(), nameOffset + 6); i++) {
            StationName name = visibleNames.get(i);
            Component text = name.component(registries());
            int y = LIST_TOP + (i - nameOffset) * 14;
            screen.card(NAME_X, y, NAME_WIDTH, 13, text, () -> {
                selected = name;
                screen.redraw();
            });
            boolean active = name.equals(selected);
            if (active) highlight(NAME_X, y, NAME_WIDTH, 13);
            screen.caption(text, NAME_X + 5, y + 2, NAME_WIDTH - 10, active ? AMBER : TEXT);
        }
        int y = 196;
        screen.button(NAME_X, y, 65, label("station_names_add"), AMBER, () -> edit(true));
        screen.button(275, y, 49, label("station_names_rename"), METAL, () -> edit(false)).active = selected != null;
        screen.button(328, y, 43, label("remove"), METAL, () -> remove(id)).active = selected != null;
        if (visibleNames.size() > 6) arrows(378, y, false);
    }

    private void edit(boolean add) {
        adding = add;
        editing = true;
        mode = 0;
        draft = "";
        color = "";
        bold = false;
        italic = false;
        if (!add && selected != null) {
            JsonElement entry = selected.jsonValue();
            if (entry.isJsonPrimitive() && entry.getAsJsonPrimitive().isString()) {
                draft = entry.getAsString();
            } else if (entry.isJsonObject() && ConfigNames.simpleStyle(entry.getAsJsonObject())) {
                mode = entry.getAsJsonObject().has("translate") ? 1 : 0;
                draft = entry.getAsJsonObject().get(mode == 1 ? "translate" : "text").getAsString();
                readStyle(entry.getAsJsonObject());
            } else {
                mode = 2;
                draft = new com.google.gson.GsonBuilder().setPrettyPrinting().create().toJson(entry);
            }
        }
        updatePreview();
        screen.redraw();
    }

    private void editor() {
        screen.heading(label(adding ? "station_names_add" : "station_names_rename"), label("name_edit_hint"));
        screen.footerNote(label("name_draft_footer"));
        String[] tabs = {"literal", "translate", "json"};
        int[] positions = {96, 150, 199};
        int[] widths = {51, 46, 74};
        for (int i = 0; i < tabs.length; i++) {
            int index = i;
            screen.button(positions[i], screen.body(), widths[i], label(tabs[i]), i == mode ? AMBER : METAL,
                () -> switchMode(index));
        }
        int contentWidth = screen.right() - screen.left();
        int fieldWidth = contentWidth - 5;
        int previewWidth = contentWidth - 14;
        screen.caption(label(tabs[mode]), screen.left() + 2, 95, contentWidth, MUTED);
        screen.field(screen.left(), 106, fieldWidth, label(tabs[mode]), draft, 8192, value -> {
            draft = value;
            updatePreview();
        });
        if (mode != 2) {
            screen.caption(label("color"), screen.left() + 2, 128, 100, MUTED);
            screen.caption(label("type_style"), 211, 128, 100, MUTED);
            screen.colorPicker(color, value -> {
                color = value;
                updatePreview();
            });
            screen.button(210, 140, 56, label("bold"), bold ? AMBER : METAL, () -> {
                bold = !bold;
                updatePreview();
                screen.redraw();
            });
            screen.button(269, 140, 56, label("italic"), italic ? AMBER : METAL, () -> {
                italic = !italic;
                updatePreview();
                screen.redraw();
            });
        }
        screen.row(screen.left(), 180, fieldWidth, 41, 0xFF322B20);
        screen.row(screen.left(), 180, 2, 41, AMBER);
        screen.caption(label("preview"), screen.left() + 7, 186, previewWidth, AMBER);
        screen.button(326, screen.footer(), 46, label("cancel"), METAL, () -> {
            editing = false;
            screen.redraw();
        });
        screen.button(375, screen.footer(), 46, label("save_to_list"), AMBER, this::confirm);
    }

    private void switchMode(int next) {
        if (next == mode) return;
        if (next == 2) {
            draft = entry().toString();
        } else if (mode == 2) {
            try {
                JsonElement current = JsonParser.parseString(draft);
                Component parsed = StationName.component(current, registries()).component(registries());
                if (current.isJsonObject()) readStyle(current.getAsJsonObject());
                if (next == 1 && current.isJsonObject() && current.getAsJsonObject().has("translate")) {
                    draft = current.getAsJsonObject().get("translate").getAsString();
                } else if (next == 0 && current.isJsonObject() && current.getAsJsonObject().has("text")) {
                    draft = current.getAsJsonObject().get("text").getAsString();
                } else {
                    draft = parsed.getString();
                }
            } catch (RuntimeException invalid) {
                draft = "";
            }
        }
        mode = next;
        updatePreview();
        screen.redraw();
    }

    private void readStyle(JsonObject value) {
        color = value.has("color") ? value.get("color").getAsString() : "";
        bold = value.has("bold") && value.get("bold").getAsBoolean();
        italic = value.has("italic") && value.get("italic").getAsBoolean();
    }

    private JsonElement entry() {
        if (mode == 2) return JsonParser.parseString(draft);
        if (mode == 0 && color.isBlank() && !bold && !italic) return new JsonPrimitive(draft);
        JsonObject value = new JsonObject();
        value.addProperty(mode == 0 ? "text" : "translate", draft);
        if (!color.isBlank()) value.addProperty("color", color.trim());
        if (bold) value.addProperty("bold", true);
        if (italic) value.addProperty("italic", true);
        return value;
    }

    void renderPreview(net.minecraft.client.gui.GuiGraphics graphics, net.minecraft.client.gui.Font font) {
        if (editing && screen.editable()) drawText(graphics, font, preview, 103, 200, 307, draftName == null ? MUTED : TEXT, 1.26f, false);
    }

    private void updatePreview() {
        try {
            draftName = StationName.component(entry(), registries());
            preview = draftName.component(registries());
        } catch (RuntimeException invalid) {
            draftName = null;
            preview = label("invalid_name");
        }
    }

    private void confirm() {
        if (draftName == null) {
            screen.message(label("station_names_invalid"));
            return;
        }
        var group = group(groupId);
        var names = new ArrayList<>(group.names());
        if ((adding || !draftName.equals(selected)) && names.contains(draftName)) {
            screen.message(label("station_names_duplicate"));
            return;
        }
        if (adding) names.add(draftName);
        else names.set(names.indexOf(selected), draftName);
        change(groupId, new StationNameGroup(group.enabled(), names));
        editing = false;
        selected = draftName;
        String filter = query.strip().toLowerCase(Locale.ROOT);
        if (!matchesGroup(groupId, filter) && !draftName.matches(filter)) query = "";
        screen.message(Component.empty());
    }

    private void remove(String id) {
        var group = group(id);
        var names = new ArrayList<>(group.names());
        names.remove(selected);
        change(id, new StationNameGroup(group.enabled(), names));
        screen.message(Component.empty());
    }

    private void change(String id, StationNameGroup group) {
        if (group.equals(saved.get(id))) changes.remove(id);
        else changes.put(id, group);
    }

    private void save() {
        for (var entry : List.copyOf(changes.entrySet())) {
            String id = entry.getKey();
            try {
                TrainTemplates.saveStationNameGroup(id, saved.get(id), entry.getValue());
                saved.put(id, entry.getValue());
                changes.remove(id);
            } catch (IOException | RuntimeException failure) {
                LogUtils.getLogger().warn("Could not save station name group {}", id, failure);
                screen.message(label("station_names_save_error", title(id)));
                return;
            }
        }
        screen.message(label("station_names_saved"));
    }

    private boolean matchesGroup(String id, String filter) {
        return matches(id, filter) || matches(title(id).getString(), filter);
    }

    private static boolean matches(String value, String filter) {
        return value.toLowerCase(Locale.ROOT).contains(filter);
    }

    private Component title(String id) {
        return id.isEmpty() ? label("station_names_local") : TrainTemplates.packLabel(id);
    }

    private StationNameGroup group(String id) {
        return changes.getOrDefault(id, saved.get(id));
    }

    private void highlight(int x, int y, int width, int height) {
        screen.row(x, y, width, height, SELECTED);
        screen.row(x, y, 2, height, AMBER);
    }

    private void arrows(int x, int y, boolean groups) {
        int offset = groups ? groupOffset : nameOffset;
        int max = groups ? visibleGroups.size() - GROUP_ROWS : visibleNames.size() - 6;
        screen.button(x, y, 18, Component.literal("▲"), METAL, () -> move(groups, -1)).active = offset > 0;
        screen.button(x + 21, y, 18, Component.literal("▼"), METAL, () -> move(groups, 1)).active = offset < max;
    }

    boolean scroll(double x, double y, int step) {
        if (editing || y < 88 || y >= 233 || x < GROUP_X || x >= 417) return false;
        move(x < NAME_X, step);
        return true;
    }

    private void move(boolean groups, int step) {
        if (groups) groupOffset = Math.clamp(groupOffset + step, 0, Math.max(0, visibleGroups.size() - GROUP_ROWS));
        else nameOffset = Math.clamp(nameOffset + step, 0, Math.max(0, visibleNames.size() - 6));
        screen.redraw();
    }
}
