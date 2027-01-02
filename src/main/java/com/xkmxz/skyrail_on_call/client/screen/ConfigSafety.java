package com.xkmxz.skyrail_on_call.client.screen;

import static com.xkmxz.skyrail_on_call.client.screen.ConfigLabels.label;
import static com.xkmxz.skyrail_on_call.client.screen.ConfigScreen.*;

import com.xkmxz.skyrail_on_call.config.Config;
import java.util.Map;
import java.util.function.Consumer;
import net.minecraft.network.chat.Component;

final class ConfigSafety {
    private final ModConfigScreen screen;
    private boolean prevent;
    private boolean intercept;
    private String slow, stop;

    ConfigSafety(ModConfigScreen screen) {
        this.screen = screen;
    }

    void open() {
        if (!screen.editable()) return;
        prevent = Config.preventCollisions();
        intercept = Config.interceptCollisions();
        slow = Integer.toString(Config.slowDistance());
        stop = Integer.toString(Config.stopDistance());
    }

    void load(Map<String, String> values) {
        prevent = Boolean.parseBoolean(values.get("safety.preventCollisions"));
        intercept = Boolean.parseBoolean(values.get("safety.interceptCollisions"));
        slow = values.get("safety.slowDistance");
        stop = values.get("safety.stopDistance");
    }

    void render() {
        boolean local = screen.settingsReady();
        screen.heading(label("safety"), label(local ? "safety_hint" : "readonly_hint"));
        toggle(73, "preventCollisions", prevent, () -> prevent = !prevent);
        distance(107, "slowDistance", slow, Config.DEFAULT_SLOW, Config.MIN_SLOW, Config.MAX_SLOW, value -> slow = value);
        distance(146, "stopDistance", stop, Config.DEFAULT_STOP, Config.MIN_STOP, Config.MAX_STOP, value -> stop = value);
        toggle(185, "interceptCollisions", intercept, () -> intercept = !intercept);
        screen.caption(label("safety.rule"), 97, 225, 317, MUTED);
        screen.footerNote(label("run_source"));
        if (!local) {
            screen.back(screen::onClose);
            return;
        }
        screen.button(241, screen.footer(), 78, label("performance.reset"), METAL, () -> {
            prevent = intercept = true;
            slow = Integer.toString(Config.DEFAULT_SLOW);
            stop = Integer.toString(Config.DEFAULT_STOP);
            screen.message(Component.empty());
        });
        screen.button(324, screen.footer(), 47, label("back"), METAL, screen::onClose);
        screen.button(375, screen.footer(), 47, label("apply"), AMBER, this::apply).active = screen.canApplySettings();
    }

    private void toggle(int y, String option, boolean enabled, Runnable change) {
        boolean local = screen.settingsReady();
        screen.row(96, y, 319, 30, CARD);
        screen.caption(label("safety." + option), 103, y + 4, 217, TEXT);
        screen.caption(label("safety." + option + "_hint"), 103, y + 17, 217, MUTED);
        var title = label(local ? enabled ? "toggle_on" : "toggle_off" : "compatibility_unreadable");
        screen.button(326, y + 7, 81, title, local && enabled ? AMBER : METAL, () -> {
            change.run();
            screen.message(Component.empty());
        }).active = local;
    }

    private void distance(int y, String option, String value, int initial, int min, int max, Consumer<String> edit) {
        var title = label("safety." + option);
        var unit = label("safety.blocks");
        screen.row(96, y, 319, 35, CARD);
        screen.caption(title, 103, y + 2, 217, TEXT);
        screen.caption(label("safety." + option + "_hint"), 103, y + 13, 217, MUTED);
        screen.caption(label("performance.range", initial, unit, min, max, unit), 103, y + 24, 217, AMBER);
        if (screen.settingsReady()) {
            screen.field(326, y + 9, 53, title, value, 4, edit).setFilter(s -> s.chars().allMatch(Character::isDigit));
            screen.caption(unit, 383, y + 13, 31, MUTED);
        } else {
            screen.caption(Component.literal("—"), 350, y + 13, 20, MUTED);
        }
    }

    private void apply() {
        if (!screen.settingsReady()) return;
        int slowValue = slow.isEmpty() ? 0 : Integer.parseInt(slow);
        int stopValue = stop.isEmpty() ? 0 : Integer.parseInt(stop);
        if (slowValue < Config.MIN_SLOW || slowValue > Config.MAX_SLOW) {
            screen.message(label("performance.invalid", label("safety.slowDistance"), Config.MIN_SLOW, Config.MAX_SLOW));
        } else if (stopValue < Config.MIN_STOP || stopValue > Config.MAX_STOP) {
            screen.message(label("performance.invalid", label("safety.stopDistance"), Config.MIN_STOP, Config.MAX_STOP));
        } else if (stopValue >= slowValue) {
            screen.message(label("safety.invalid"));
        } else {
            boolean active = prevent;
            boolean guard = intercept;
            if (screen.settings != null) {
                screen.settings.save("safety", Map.of(
                    "safety.preventCollisions", Boolean.toString(active),
                    "safety.interceptCollisions", Boolean.toString(guard),
                    "safety.slowDistance", Integer.toString(slowValue),
                    "safety.stopDistance", Integer.toString(stopValue)));
                return;
            }
            screen.saveCommon(() -> Config.saveSafety(active, guard, slowValue, stopValue));
        }
    }
}
