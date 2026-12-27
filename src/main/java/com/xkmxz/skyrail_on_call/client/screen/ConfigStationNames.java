package com.xkmxz.skyrail_on_call.client.screen;

import static com.xkmxz.skyrail_on_call.client.screen.ClaimGui.*;
import static com.xkmxz.skyrail_on_call.client.screen.ConfigLabels.label;
import static com.xkmxz.skyrail_on_call.client.screen.ModConfigScreen.RULE;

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
import javax.annotation.Nullable;
import net.minecraft.client.gui.components.EditBox;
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
    @Nullable private String groupId;
    @Nullable private StationName selected;
    private int groupOffset;
    private int nameOffset;
    private boolean editing;
    private boolean adding;
    private String draftChinese = "";
    private String draftEnglish = "";
    private EditBox searchBox;

    ConfigStationNames(ModConfigScreen screen) {
        this.screen = screen;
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
        screen.actions(label("save"), this::save, !changes.isEmpty() && !editing);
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
        if (!editing && (selected == null || !visibleNames.contains(selected))) {
            selected = groupId == null || visibleNames.isEmpty() ? null : visibleNames.getFirst();
        }
        groupOffset = Math.clamp(groupOffset, 0, Math.max(0, visibleGroups.size() - GROUP_ROWS));
        nameOffset = Math.clamp(nameOffset, 0, Math.max(0, visibleNames.size() - nameRows()));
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
            }).active = !editing;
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
            }).active = !editing;
        screen.caption(label("station_name"), NAME_X + 5, 93, NAME_WIDTH - 10, MUTED);
        screen.row(NAME_X, 102, NAME_WIDTH, 1, RULE);
        if (visibleNames.isEmpty()) {
            screen.caption(label(group.names().isEmpty() ? "station_names_empty" : "station_names_no_results"),
                NAME_X + 5, LIST_TOP + 4, NAME_WIDTH - 10, MUTED);
        }
        for (int i = nameOffset; i < Math.min(visibleNames.size(), nameOffset + nameRows()); i++) {
            StationName name = visibleNames.get(i);
            Component text = Component.literal(name.display(screen.game().options.languageCode));
            int y = LIST_TOP + (i - nameOffset) * 14;
            screen.card(NAME_X, y, NAME_WIDTH, 13, text, () -> {
                selected = name;
                screen.redraw();
            }).active = !editing;
            boolean active = name.equals(selected);
            if (active) highlight(NAME_X, y, NAME_WIDTH, 13);
            screen.caption(text, NAME_X + 5, y + 2, NAME_WIDTH - 10, active ? AMBER : TEXT);
        }
        int y = editing ? 151 : 196;
        screen.button(NAME_X, y, 65, label("station_names_add"), AMBER, () -> edit(true)).active = !editing;
        screen.button(275, y, 49, label("station_names_rename"), METAL, () -> edit(false)).active = !editing && selected != null;
        screen.button(328, y, 43, label("remove"), METAL, () -> remove(id)).active = !editing && selected != null;
        if (visibleNames.size() > nameRows()) arrows(378, y, false);
        if (editing) editor(id);
    }

    private void edit(boolean add) {
        adding = add;
        editing = true;
        draftChinese = add || selected == null ? "" : selected.value("zh_cn");
        draftEnglish = add || selected == null ? "" : selected.value("en_us");
        screen.message(Component.empty());
    }

    private void editor(String id) {
        screen.row(NAME_X, 171, NAME_WIDTH, 62, 0xFF322B20);
        screen.row(NAME_X, 171, 2, 62, AMBER);
        screen.caption(label(adding ? "station_names_add" : "station_names_rename"), 212, 176, 196, AMBER);
        screen.caption(label("station_names_chinese"), 212, 190, 93, MUTED);
        screen.caption(label("station_names_english"), 311, 190, 96, MUTED);
        screen.field(212, 199, 94, label("station_names_chinese"), draftChinese, 128,
            value -> draftChinese = value);
        screen.field(311, 199, 96, label("station_names_english"), draftEnglish, 128,
            value -> draftEnglish = value);
        screen.button(312, 216, 41, label("cancel"), METAL, () -> {
            editing = false;
            screen.message(Component.empty());
        });
        screen.button(356, 216, 55, label("station_names_confirm"), AMBER, () -> confirm(id));
        searchBox.active = false;
    }

    private void confirm(String id) {
        String chinese = draftChinese.strip();
        String english = draftEnglish.strip();
        if ((!chinese.isEmpty() && !TrainTemplates.validStationName(chinese))
            || (!english.isEmpty() && !TrainTemplates.validStationName(english))) {
            screen.message(label("station_names_invalid"));
            return;
        }
        var translations = adding || selected == null ? new LinkedHashMap<String, String>()
            : new LinkedHashMap<>(selected.translations());
        translations.remove("zh_cn");
        translations.remove("en_us");
        if (translations.size() == 1 && translations.containsKey("default")) {
            translations.clear();
        }
        if (!chinese.isEmpty()) translations.put("zh_cn", chinese);
        if (!english.isEmpty()) translations.put("en_us", english);
        if (translations.isEmpty()) {
            screen.message(label("station_names_translation_required"));
            return;
        }
        boolean unchangedLegacyFormat = !adding && selected != null
            && selected.translations().size() == 1 && selected.translations().containsKey("default")
            && chinese.equals(english);
        StationName name = unchangedLegacyFormat ? StationName.legacy(chinese) : new StationName(translations);
        var group = group(id);
        var names = new ArrayList<>(group.names());
        if ((adding || !name.equals(selected)) && names.contains(name)) {
            screen.message(label("station_names_duplicate"));
            return;
        }
        if (adding) names.add(name);
        else names.set(names.indexOf(selected), name);
        change(id, new StationNameGroup(group.enabled(), names));
        editing = false;
        selected = name;
        String filter = query.strip().toLowerCase(Locale.ROOT);
        if (!matchesGroup(id, filter) && !name.matches(filter)) query = "";
        nameOffset = Math.max(0, names.indexOf(name) - nameRows() + 1);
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

    private int nameRows() {
        return editing ? 3 : 6;
    }

    private void arrows(int x, int y, boolean groups) {
        int offset = groups ? groupOffset : nameOffset;
        int max = groups ? visibleGroups.size() - GROUP_ROWS : visibleNames.size() - nameRows();
        screen.button(x, y, 18, Component.literal("▲"), METAL, () -> move(groups, -1)).active = offset > 0;
        screen.button(x + 21, y, 18, Component.literal("▼"), METAL, () -> move(groups, 1)).active = offset < max;
    }

    boolean scroll(double x, double y, int step) {
        if (y < 88 || y >= 233 || x < GROUP_X || x >= 417) return false;
        move(x < NAME_X, step);
        return true;
    }

    private void move(boolean groups, int step) {
        if (groups) groupOffset = Math.max(0, groupOffset + step);
        else nameOffset = Math.max(0, nameOffset + step);
        screen.redraw();
    }
}
