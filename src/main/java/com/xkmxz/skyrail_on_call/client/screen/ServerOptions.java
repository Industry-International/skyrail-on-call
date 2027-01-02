package com.xkmxz.skyrail_on_call.client.screen;

import com.xkmxz.skyrail_on_call.config.Config;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.common.ModConfigSpec.ConfigValue;

import static com.xkmxz.skyrail_on_call.client.screen.ConfigLabels.label;
import static com.xkmxz.skyrail_on_call.client.screen.ConfigScreen.*;

final class ServerOptions {
    private static final List<String> MODULES = List.of("monitor", "broadcast", "navigationPreview",
        "networkEstimator", "networkDiagnostics", "navigationBudget");
    private final ModConfigScreen screen;
    private final Map<String, String> draft = new LinkedHashMap<>();
    private List<ConfigValue<?>> fields = List.of();
    private String module = MODULES.getFirst();
    private int offset;

    ServerOptions(ModConfigScreen screen) {
        this.screen = screen;
    }

    String module() {
        return module;
    }

    void load(Map<String, String> values) {
        fields = Config.remoteFields().stream().filter(field -> Config.remoteModule(field).equals(module)).toList();
        draft.clear();
        for (var field : fields) {
            String key = String.join(".", field.getPath());
            draft.put(key, values.get(key));
        }
    }

    void scroll(int step) {
        if (!screen.settingsReady() || fields.size() <= 4) return;
        offset = Math.clamp(offset + step, 0, fields.size() - 4);
        screen.redraw();
    }

    void render() {
        screen.heading(label("admin.more"), label("admin.modules"));
        for (int i = 0; i < MODULES.size(); i++) {
            String target = MODULES.get(i);
            screen.button(96 + i % 3 * 108, 70 + i / 3 * 18, 104, label("admin." + target),
                module.equals(target) ? AMBER : METAL, () -> {
                    if (module.equals(target)) return;
                    module = target;
                    offset = 0;
                    screen.openExtra();
                });
        }
        screen.button(324, screen.footer(), 47, label("back"), METAL, screen::onClose);
        if (!screen.settingsReady()) return;
        for (int i = offset; i < Math.min(offset + 4, fields.size()); i++) {
            var field = fields.get(i);
            String key = String.join(".", field.getPath());
            String value = draft.get(key);
            int y = 108 + 34 * (i - offset);
            screen.row(96, y, 314, 31, CARD);
            var title = label("admin." + key);
            screen.caption(title, 103, y + 4, 206, TEXT);
            screen.caption(Component.literal(key), 103, y + 17, 206, MUTED);
            if (field.getDefault() instanceof Boolean) {
                boolean enabled = Boolean.parseBoolean(value);
                screen.button(317, y + 8, 86, label(enabled ? "toggle_on" : "toggle_off"),
                    enabled ? AMBER : METAL, () -> {
                        draft.put(key, Boolean.toString(!enabled));
                        screen.message(Component.empty());
                    });
            } else {
                screen.field(317, y + 8, 86, title, value, 10, v -> draft.put(key, v))
                    .setFilter(v -> v.chars().allMatch(Character::isDigit));
            }
        }
        if (fields.size() > 4) {
            int height = 532 / fields.size();
            screen.row(413, 108, 3, 133, INK);
            screen.row(413, 108 + (133 - height) * offset / (fields.size() - 4), 3, height, METAL);
        }
        screen.button(241, screen.footer(), 78, label("performance.reset"), METAL, () -> {
            for (var field : fields) draft.put(String.join(".", field.getPath()), field.getDefault().toString());
            screen.message(Component.empty());
        });
        screen.button(375, screen.footer(), 47, label("apply"), AMBER, this::apply).active = screen.canApplySettings();
    }

    private void apply() {
        for (int i = 0; i < fields.size(); i++) {
            var field = fields.get(i);
            if (!(field.getDefault() instanceof Integer)) continue;
            String key = String.join(".", field.getPath());
            try {
                if (field.getSpec().test(Integer.valueOf(draft.get(key)))) continue;
            } catch (NumberFormatException ignored) {
                // 空值或整数溢出时定位到对应行。
            }
            offset = Math.max(0, i - 3);
            screen.message(label("admin.invalid", label("admin." + key)));
            return;
        }
        screen.settings.save(module, draft);
    }
}
