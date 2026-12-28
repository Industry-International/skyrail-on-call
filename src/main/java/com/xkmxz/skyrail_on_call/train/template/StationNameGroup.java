package com.xkmxz.skyrail_on_call.train.template;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.KeybindContents;
import net.minecraft.network.chat.contents.TranslatableContents;

public record StationNameGroup(boolean enabled, List<StationNameGroup.StationName> names) {
    public StationNameGroup {
        names = List.copyOf(new LinkedHashSet<>(names));
    }

    public record StationName(String json) {
        public StationName {
            JsonElement value = JsonParser.parseString(json);
            Component component = parse(value, RegistryAccess.EMPTY);
            validate(component);
            json = value.toString();
        }

        public static StationName legacy(String name) {
            return new StationName(new JsonPrimitive(name).toString());
        }

        public static StationName component(JsonElement value, RegistryAccess registries) {
            Component parsed = parse(value, registries);
            validate(parsed);
            return new StationName(value.toString());
        }

        public Component component(RegistryAccess registries) {
            return parse(JsonParser.parseString(json), registries);
        }

        public JsonElement jsonValue() {
            return JsonParser.parseString(json);
        }

        public boolean matches(String query) {
            return component(RegistryAccess.EMPTY).getString().toLowerCase(java.util.Locale.ROOT).contains(query);
        }

        private static void validate(Component component) {
            var text = new StringBuilder();
            if (component != null) appendUnresolved(component, text);
            if (!TrainTemplates.validStationName(text.toString())) {
                throw new IllegalArgumentException("Invalid station name component");
            }
        }

        // Resolving a translation here can re-enter the style pack loader before its catalog is ready.
        private static void appendUnresolved(Component component, StringBuilder text) {
            switch (component.getContents()) {
                case TranslatableContents translated -> {
                    validateKey(translated.getKey());
                    String fallback = translated.getFallback();
                    text.append(fallback == null ? "_" : fallback);
                    for (Object argument : translated.getArgs()) {
                        var argumentText = new StringBuilder();
                        if (argument instanceof Component child) {
                            appendUnresolved(child, argumentText);
                        } else {
                            argumentText.append(argument);
                        }
                        if (!argumentText.isEmpty() && (argumentText.codePointCount(0, argumentText.length()) > 64
                            || argumentText.codePoints().anyMatch(Character::isISOControl))) {
                            throw new IllegalArgumentException("Invalid station name translation argument");
                        }
                    }
                }
                case KeybindContents keybind -> {
                    validateKey(keybind.getName());
                    text.append('_');
                }
                default -> component.getContents().visit(value -> {
                    text.append(value);
                    return Optional.empty();
                });
            }
            for (Component sibling : component.getSiblings()) appendUnresolved(sibling, text);
        }

        private static void validateKey(String key) {
            if (key.isBlank() || key.codePoints().anyMatch(c -> Character.isWhitespace(c) || Character.isISOControl(c))) {
                throw new IllegalArgumentException("Invalid station name translation key");
            }
        }

        private static Component parse(JsonElement value, RegistryAccess registries) {
            if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()) {
                return Component.literal(value.getAsString());
            }
            if (value.isJsonObject()) return Component.Serializer.fromJson(value, registries);
            throw new IllegalArgumentException("Expected a text component string or object");
        }
    }

    static StationNameGroup read(boolean enabled, JsonObject pool) {
        var names = new ArrayList<StationName>();
        for (JsonElement entry : pool.getAsJsonArray("names")) {
            if (entry.isJsonPrimitive() && entry.getAsJsonPrimitive().isString()) {
                names.add(StationName.legacy(entry.getAsString()));
            } else if (entry.isJsonObject() && isLocalizedMap(entry.getAsJsonObject())) {
                names.add(StationName.legacy(legacyValue(entry.getAsJsonObject())));
            } else if (entry.isJsonObject()) {
                names.add(StationName.component(entry, RegistryAccess.EMPTY));
            } else {
                throw new IllegalArgumentException("Expected a station name string or text component");
            }
        }
        return new StationNameGroup(enabled, names);
    }

    private static boolean isLocalizedMap(JsonObject value) {
        Set<String> componentKeys = Set.of("text", "translate", "score", "selector", "keybind", "nbt",
            "extra", "with", "fallback", "color", "bold", "italic", "underlined", "strikethrough",
            "obfuscated", "insertion", "font", "clickEvent", "hoverEvent");
        if (value.keySet().stream().anyMatch(componentKeys::contains)) return false;
        return !value.isEmpty() && value.entrySet().stream().allMatch(entry ->
            entry.getValue().isJsonPrimitive() && entry.getValue().getAsJsonPrimitive().isString()
                && (entry.getKey().equals("default") || entry.getKey().matches("[a-z]{2,3}(_[a-z0-9]{2,8})?")));
    }

    private static String legacyValue(JsonObject translations) {
        for (String key : List.of("default", "en_us", "zh_cn")) {
            if (translations.has(key)) return translations.get(key).getAsString();
        }
        return translations.entrySet().stream().min(Map.Entry.comparingByKey())
            .orElseThrow().getValue().getAsString();
    }

    JsonArray jsonNames() {
        var list = new JsonArray();
        names.forEach(name -> list.add(name.jsonValue()));
        return list;
    }
}
