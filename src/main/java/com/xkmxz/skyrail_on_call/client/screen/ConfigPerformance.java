package com.xkmxz.skyrail_on_call.client.screen;

import static com.xkmxz.skyrail_on_call.client.screen.ConfigLabels.label;
import static com.xkmxz.skyrail_on_call.client.screen.ConfigScreen.*;

import com.xkmxz.skyrail_on_call.config.Config;
import java.util.Map;
import com.xkmxz.skyrail_on_call.config.Config.Performance;
import java.util.EnumMap;
import net.minecraft.network.chat.Component;
import net.minecraft.client.Minecraft;

final class ConfigPerformance {
    private enum Group {
        DISPATCH("dispatch", Performance.DISPATCH_LIMIT, Performance.CHUNKS, Performance.CHECKS),
        CACHE("cache", Performance.SNAPSHOTS, Performance.PREPARATIONS, Performance.BUDGET,
            Performance.APPROACH_CACHE, Performance.GEOMETRY_CACHE, Performance.PREVIEW_LIMIT,
            Performance.DISK_MB, Performance.DISK_DAYS, Performance.CARRIAGE_FILES, Performance.CARRIAGE_READS, Performance.IO_BATCHES,
            Performance.WARMUP_STEPS, Performance.WARMUP_MS,
            Performance.WARMUP_MICROS, Performance.WARMUP_RESUME_MS, Performance.WARMUP_HEALTHY),
        TRAFFIC("traffic", Performance.NAVIGATION, Performance.MEETINGS, Performance.CYCLES,
            Performance.PASSENGER_STATUS),
        PROBE("probe", Performance.PROBES, Performance.REQUEST_PROBES, Performance.BRANCHES,
            Performance.SIDE_STEPS, Performance.DISTANCE),
        BUDGET("budget", Performance.DISPATCH_MS, Performance.SAMPLES, Performance.SIGNAL_SEARCH,
            Performance.REVIEW, Performance.SEARCH_LIMIT),
        TIMING("timing", Performance.APPROACH_SECONDS, Performance.LOAD_SECONDS,
            Performance.CANDIDATE_SECONDS, Performance.PREP_SECONDS, Performance.REROUTE_TICKS);

        final String key;
        final Performance[] options;

        Group(String key, Performance... options) {
            this.key = "performance." + key;
            this.options = options;
        }
    }

    private final ModConfigScreen screen;
    private final EnumMap<Performance, String> draft = new EnumMap<>(Performance.class);
    private Group group = Group.DISPATCH;
    private int offset;
    private Group parent = Group.DISPATCH;

    private boolean advanced() {
        return group.ordinal() >= Group.PROBE.ordinal();
    }

    boolean back() {
        if (!advanced()) return false;
        group = parent;
        offset = 0;
        screen.message(Component.empty());
        return true;
    }

    ConfigPerformance(ModConfigScreen screen) {
        this.screen = screen;
    }

    void openCache() {
        open();
        group = Group.CACHE;
    }

    void open() {
        group = Group.DISPATCH;
        offset = 0;
        draft.clear();
        if (screen.editable()) {
            for (Performance option : Performance.values()) draft.put(option, Integer.toString(option.get()));
        }
    }

    void load(Map<String, String> values) {
        for (Performance option : Performance.values()) draft.put(option, values.get("performance." + option.key));
    }

    private static int visibleRows(Group tab) {
        return Math.min(4, tab.options.length);
    }

    void scroll(int step) {
        int next = Math.clamp(offset + step, 0, group.options.length - visibleRows(group));
        if (offset == next) return;
        offset = next;
        screen.redraw();
    }

    void render() {
        boolean editable = screen.settingsReady();
        screen.heading(label(advanced() ? "performance.advanced" : "performance"), label(editable ? group.key + "_hint" : "readonly_hint"));
        var client = Minecraft.getInstance();
        screen.button(311, 33, 104, PerformanceScreen.titleText(), AMBER,
            () -> client.setScreen(new PerformanceScreen(screen))).active = client.player != null;
        if (!advanced()) {
            screen.button(201, 33, 106, label("performance.advanced"), METAL, () -> {
                parent = group;
                group = Group.PROBE;
                offset = 0;
                screen.message(Component.empty());
            });
        }
        var tabs = advanced() ? new Group[] {Group.PROBE, Group.BUDGET, Group.TIMING}
            : new Group[] {Group.DISPATCH, Group.CACHE, Group.TRAFFIC};
        for (int index = 0; index < tabs.length; index++) {
            Group tab = tabs[index];
            screen.button(96 + index * 108, 72, 104, label(tab.key), tab == group ? AMBER : METAL, () -> {
                if (group != tab) offset = 0;
                group = tab;
                screen.message(Component.empty());
            });
        }
        int rows = visibleRows(group);
        boolean compact = rows == 4;
        int y = compact ? 91 : 93;
        for (int i = 0; i < rows; i++) {
            renderOption(group.options[offset + i], y, compact ? 35 : 46, editable);
            y += compact ? 38 : 50;
        }
        if (group.options.length > rows) {
            int height = 149 * rows / group.options.length;
            int top = 91 + (149 - height) * offset / (group.options.length - rows);
            screen.row(413, 91, 3, 149, INK);
            screen.row(413, top, 3, height, METAL);
        }
        screen.footerNote(label("run_source"));
        if (!editable) {
            screen.back(screen::onClose);
            return;
        }
        screen.button(241, screen.footer(), 78, label("performance.reset"), METAL, this::reset);
        screen.button(324, screen.footer(), 47, label("back"), METAL, screen::onClose);
        screen.button(375, screen.footer(), 47, label("apply"), AMBER, this::apply).active = screen.canApplySettings();
    }

    private void renderOption(Performance option, int y, int height, boolean editable) {
        String key = "performance." + option.key;
        Component unit = label(key + "_unit");
        int fieldY = y + (height - 16) / 2;
        int fieldWidth = group.options.length > 4 ? 83 : 89;
        screen.row(96, y, 231 + fieldWidth, height, CARD);
        screen.caption(label(key), 103, y + 3, 185, TEXT);
        screen.caption(label(key + "_hint"), 103, y + height / 2 - 4, 185, MUTED);
        screen.caption(label("performance.range", option.initial, unit, option.min, option.max, unit),
            103, y + height - 11, 185, AMBER);
        if (editable) {
            screen.field(293, fieldY, fieldWidth, label(key), draft.get(option), 10, value -> draft.put(option, value));
        } else {
            screen.caption(Component.literal("—"), 334, fieldY + 4, 20, MUTED);
        }
        screen.caption(unit, 297 + fieldWidth, fieldY + 4, 30, MUTED);
    }

    private void reset() {
        for (Performance option : group.options) draft.put(option, Integer.toString(option.initial));
        screen.message(Component.empty());
    }

    private void apply() {
        if (!screen.settingsReady()) return;
        var values = new EnumMap<Performance, Integer>(Performance.class);
        for (Group tab : Group.values()) {
            for (int i = 0; i < tab.options.length; i++) {
                Performance option = tab.options[i];
                try {
                    int value = Integer.parseInt(draft.get(option));
                    if (value >= option.min && value <= option.max) {
                        values.put(option, value);
                        continue;
                    }
                } catch (NumberFormatException ignored) {
                    // 非整数与越界输入共用同一条范围提示。
                }
                group = tab;
                offset = Math.max(0, i + 1 - visibleRows(tab));
                screen.message(label("performance.invalid", label("performance." + option.key), option.min, option.max));
                return;
            }
        }
        if (screen.settings != null) {
            if (values.get(Performance.WARMUP_RESUME_MS) >= values.get(Performance.WARMUP_MS)) {
                group = Group.CACHE;
                offset = group.options.length - visibleRows(group);
                screen.message(label("admin.warmup"));
                return;
            }
            var changes = new java.util.LinkedHashMap<String, String>();
            values.forEach((option, value) -> changes.put("performance." + option.key, value.toString()));
            screen.settings.save("performance", changes);
            return;
        }
        screen.saveCommon(() -> Config.savePerformance(values));
    }
}
