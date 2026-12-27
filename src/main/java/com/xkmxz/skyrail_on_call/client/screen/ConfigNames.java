package com.xkmxz.skyrail_on_call.client.screen;

import static com.xkmxz.skyrail_on_call.client.screen.ClaimGui.*;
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

    private RegistryAccess registries() {
        return screen.game().level == null ? RegistryAccess.EMPTY : screen.game().level.registryAccess();
    }

    void render() {
        int x = screen.left(), y = screen.body(), w = screen.right() - x;
        if (!screen.editable()) {
            screen.caption(label("server_hint"), x, y, w, MUTED);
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
            screen.caption(label("names_error"), x, y, w, AMBER);
            return;
        }
        if (editing) {
            editor(x, y, w);
            return;
        }
        screen.caption(label("names_hint"), x, y, w, MUTED);
        int count = Math.max(1, (screen.footer() - y - 54) / 20);
        offset = Math.clamp(offset, 0, Math.max(0, entries.size() - count));
        for (int i = offset; i < Math.min(entries.size(), offset + count); i++) {
            int index = i;
            Component name;
            try {
                name = TrainNames.parseName(entries.get(i), registries());
            } catch (RuntimeException invalid) {
                name = label("invalid_name");
            }
            screen.button(x, y + 15 + (i - offset) * 20, w, name, i == selected ? AMBER : WELL, () -> {
                selected = index;
                screen.redraw();
            });
        }
        int bar = screen.footer() - 21;
        int action = Math.min(74, (w - 47) / 3);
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
            } else {
                mode = 2;
                draft = entry.toString();
            }
        }
        updatePreview();
        screen.redraw();
    }

    private void editor(int x, int y, int w) {
        String[] tabs = {"literal", "translate", "json"};
        for (int i = 0; i < tabs.length; i++) {
            int index = i;
            screen.button(x + i * (w / 3), y, w / 3 - 3, label(tabs[i]), i == mode ? AMBER : METAL, () -> {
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
        screen.field(x, y + 24, w, label(tabs[mode]), draft, 8192, value -> {
            draft = value;
            updatePreview();
        });
        if (mode != 2) {
            screen.field(x, y + 49, w / 2 - 3, label("color"), color, 32, value -> {
                color = value;
                updatePreview();
            });
            screen.button(x + w / 2, y + 49, w / 4 - 3, label("bold"), bold ? AMBER : METAL, () -> {
                bold = !bold;
                updatePreview();
                screen.redraw();
            });
            screen.button(x + w * 3 / 4, y + 49, w / 4 - 2, label("italic"), italic ? AMBER : METAL, () -> {
                italic = !italic;
                updatePreview();
                screen.redraw();
            });
            screen.caption(label("color_hint"), x, y + 69, w, MUTED);
        }
        screen.caption(label("preview"), x, y + 87, w, AMBER);
        screen.row(x, y + 98, w, 22, WELL);
        screen.button(screen.right() - 118, screen.footer(), 55, label("cancel"), METAL, () -> {
            editing = false;
            screen.redraw();
        });
        screen.button(screen.right() - 59, screen.footer(), 59, label("apply"), AMBER, () -> {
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
        if (editing && screen.editable()) text(graphics, font, preview, screen.left() + 5, screen.body() + 105,
            screen.right() - screen.left() - 10, TEXT);
    }
}
