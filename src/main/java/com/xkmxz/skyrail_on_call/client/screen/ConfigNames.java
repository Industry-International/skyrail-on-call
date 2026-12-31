package com.xkmxz.skyrail_on_call.client.screen;

import static com.xkmxz.skyrail_on_call.client.screen.ConfigScreen.*;
import static com.xkmxz.skyrail_on_call.client.screen.ConfigLabels.label;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import com.xkmxz.skyrail_on_call.config.TrainNames;
import java.io.IOException;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.chat.Component;

final class ConfigNames {
    private final ModConfigScreen screen;
    private JsonArray entries;
    private boolean unreadable;
    private int selected = -1;
    private int offset;
    private boolean editing;
    private int mode;
    private String draft = "";
    private String color = "";
    private boolean bold;
    private boolean italic;
    private Component preview = Component.empty();

    ConfigNames(ModConfigScreen screen) { this.screen = screen; }

    @SuppressWarnings("resource")
    private RegistryAccess registries() {
        return screen.game().level == null ? RegistryAccess.EMPTY : screen.game().level.registryAccess();
    }

    void render() {
        int x = screen.left(), y = screen.body(), w = screen.right() - x;
        if (!screen.editable()) {
            screen.heading(label("names"), label("readonly_hint"));
            screen.notice(73, label("unavailable_values"), label("server_hint"));
            screen.back(screen::onClose);
            return;
        }
        if (entries == null) {
            try {
                entries = TrainNames.readEntries();
                if (entries == null) throw new IllegalArgumentException();
            } catch (IOException | RuntimeException failure) {
                unreadable = true;
                entries = new JsonArray();
            }
        }
        if (unreadable) {
            screen.heading(label("names"), label("names_hint"));
            screen.notice(73, label("names_error"), Component.empty());
            screen.back(screen::onClose);
            return;
        }
        if (editing) {
            editor(x, y, w);
            return;
        }
        screen.heading(label("names"), label("names_hint"));
        screen.row(96, 73, 321, 15, 0xFF403C33);
        screen.caption(label("name_preview_column"), 102, 76, 74, AMBER);
        screen.caption(label("name_source_column"), 184, 76, 147, AMBER);
        screen.caption(label("name_style_column"), 341, 76, 70, AMBER);
        int count = 3;
        offset = Math.clamp(offset, 0, Math.max(0, entries.size() - count));
        for (int i = offset; i < Math.min(entries.size(), offset + count); i++) {
            int index = i;
            Component name;
            try {
                name = TrainNames.parseName(entries.get(i), registries());
            } catch (RuntimeException invalid) {
                name = label("invalid_name");
            }
            var entry = entries.get(i);
            var object = entry.isJsonObject() ? entry.getAsJsonObject() : null;
            int py = 91 + (i - offset) * 23;
            screen.card(x, py, w, 21, name, () -> {
                selected = index;
                screen.redraw();
            });
            if (i == selected) {
                screen.row(x, py, w, 21, 0xFF513923);
                screen.row(x, py, 2, 21, AMBER);
            }
            screen.caption(name, 102, py + 6, 74, TEXT);
            Component source = object != null && object.has("translate") && object.get("translate").isJsonPrimitive()
                ? Component.literal(object.get("translate").getAsString()) : label(entry.isJsonPrimitive() ? "literal" : "json");
            screen.caption(source, 184, py + 6, 147, MUTED);
            var style = name.getStyle();
            var styleName = Component.empty();
            if (style.getColor() != null) styleName.append(style.getColor().serialize());
            if (style.isBold()) styleName.append(" ").append(label("bold"));
            if (style.isItalic()) styleName.append(" ").append(label("italic"));
            screen.caption(styleName.getString().isBlank() ? label("default_style") : styleName, 341, py + 6, 70, MUTED);
        }
        screen.notice(195, label("names_source"), label("names_format"));
        screen.footerNote(label("names_footer"));
        int bar = 165;
        int action = 62;
        screen.button(x, bar, action, label("add"), AMBER, () -> edit(-1));
        screen.button(x + action + 2, bar, action, label("edit"), METAL, () -> edit(selected)).active = selected >= 0;
        screen.button(x + 2 * (action + 2), bar, action, label("remove"), METAL, () -> {
            entries.remove(selected);
            selected = -1;
            screen.redraw();
        }).active = selected >= 0;
        screen.button(x + w - 40, bar, 18, Component.literal("▲"), METAL, () -> {
            offset--;
            screen.redraw();
        }).active = offset > 0;
        screen.button(x + w - 19, bar, 18, Component.literal("▼"), METAL, () -> {
            offset++;
            screen.redraw();
        }).active = offset + count < entries.size();
        screen.actions(label("save"), () -> {
            try {
                TrainNames.saveEntries(entries, registries());
                screen.message(label("names_restart"));
            } catch (IOException | RuntimeException error) {
                screen.message(label("save_failed"));
            }
        }, true);
    }

    private void edit(int index) {
        selected = index;
        editing = true;
        mode = 0;
        draft = "";
        color = "";
        bold = italic = false;
        if (index >= 0) {
            var entry = entries.get(index);
            if (entry.isJsonPrimitive() && entry.getAsJsonPrimitive().isString()) {
                draft = entry.getAsString();
            } else if (entry.isJsonObject() && simpleStyle(entry.getAsJsonObject())) {
                var object = entry.getAsJsonObject();
                mode = object.has("translate") ? 1 : 0;
                draft = object.get(mode == 1 ? "translate" : "text").getAsString();
                color = object.has("color") ? object.get("color").getAsString() : "";
                bold = object.has("bold") && object.get("bold").getAsBoolean();
                italic = object.has("italic") && object.get("italic").getAsBoolean();
            } else {
                mode = 2;
                draft = entry.toString();
            }
        }
        updatePreview();
        screen.redraw();
    }

    static boolean simpleStyle(JsonObject object) {
        return object.has("translate") != object.has("text")
            && java.util.Set.of("translate", "text", "color", "bold", "italic").containsAll(object.keySet())
            && object.entrySet().stream().allMatch(entry -> entry.getValue().isJsonPrimitive());
    }

    private void editor(int x, int y, int w) {
        screen.heading(label("name_edit_title"), label("name_edit_hint"));
        screen.footerNote(label("name_draft_footer"));
        String[] tabs = {"literal", "translate", "json"};
        for (int i = 0; i < tabs.length; i++) {
            int index = i;
            int[] positions = {96, 150, 199};
            int[] widths = {51, 46, 74};
            screen.button(positions[i], y, widths[i], label(tabs[i]), i == mode ? AMBER : METAL, () -> {
                if (index != mode) {
                    if (index == 2) draft = entry().toString();
                    else if (mode == 2) {
                        try {
                            var current = entry();
                            draft = current.isJsonObject() && current.getAsJsonObject().has(tabs[index].equals("translate") ? "translate" : "text")
                                ? current.getAsJsonObject().get(tabs[index].equals("translate") ? "translate" : "text").getAsString()
                                : TrainNames.parseName(current, registries()).getString();
                        } catch (RuntimeException invalid) {
                            draft = "";
                        }
                    }
                    mode = index;
                }
                updatePreview();
                screen.redraw();
            });
        }
        screen.caption(label(tabs[mode]), x + 2, 95, w, MUTED);
        screen.field(x, 106, w - 5, label(tabs[mode]), draft, 8192, value -> {
            draft = value;
            updatePreview();
        });
        if (mode != 2) {
            screen.caption(label("color"), x + 2, 128, 100, MUTED);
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
        screen.row(x, 180, w - 5, 41, 0xFF322B20);
        screen.row(x, 180, 2, 41, AMBER);
        screen.caption(label("preview"), x + 7, 186, w - 14, AMBER);
        screen.button(326, screen.footer(), 46, label("cancel"), METAL, () -> {
            editing = false;
            screen.redraw();
        });
        screen.button(375, screen.footer(), 47, label("save_to_list"), AMBER, () -> {
            try {
                var value = entry();
                TrainNames.parseName(value, registries());
                if (selected < 0) {
                    entries.add(value);
                    selected = entries.size() - 1;
                } else entries.set(selected, value);
                editing = false;
                screen.message(Component.empty());
            } catch (RuntimeException invalid) {
                screen.message(label("invalid_name"));
            }
        });
    }

    private com.google.gson.JsonElement entry() {
        if (mode == 2) return JsonParser.parseString(draft);
        if (mode == 0 && color.isBlank() && !bold && !italic) return new JsonPrimitive(draft);
        JsonObject name = new JsonObject();
        name.addProperty(mode == 0 ? "text" : "translate", draft);
        if (!color.isBlank()) name.addProperty("color", color.trim());
        if (bold) name.addProperty("bold", true);
        if (italic) name.addProperty("italic", true);
        return name;
    }

    private void updatePreview() {
        try {
            if (mode != 2 && draft.isBlank()) throw new IllegalArgumentException();
            preview = TrainNames.parseName(entry(), registries());
        } catch (RuntimeException invalid) {
            preview = label("invalid_name");
        }
    }

    void renderPreview(net.minecraft.client.gui.GuiGraphics graphics, net.minecraft.client.gui.Font font) {
        if (editing && screen.editable()) drawText(graphics, font, preview, screen.left() + 7, 200,
            screen.right() - screen.left() - 14, TEXT, 1.26f, false);
    }
}
