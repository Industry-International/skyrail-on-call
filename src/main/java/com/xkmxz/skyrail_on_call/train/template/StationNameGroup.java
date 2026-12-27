package com.xkmxz.skyrail_on_call.train.template;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

public record StationNameGroup(boolean enabled, List<StationNameGroup.StationName> names) {
    public StationNameGroup {
        names = List.copyOf(new LinkedHashSet<>(names));
    }

    public record StationName(Map<String, String> translations) {
        public StationName {
            var normalized = new TreeMap<String, String>();
            translations.forEach((locale, text) -> {
                String key = locale.strip().toLowerCase(Locale.ROOT).replace('-', '_');
                String value = text.strip();
                if (!(key.equals("default") || key.matches("[a-z]{2,3}(_[a-z0-9]{2,8})?"))
                    || !TrainTemplates.validStationName(value)) {
                    throw new IllegalArgumentException("Invalid localized station name");
                }
                if (normalized.putIfAbsent(key, value) != null) {
                    throw new IllegalArgumentException("Duplicate station name locale: " + key);
                }
            });
            if (normalized.isEmpty()) {
                throw new IllegalArgumentException("A station name needs at least one translation");
            }
            translations = Collections.unmodifiableMap(normalized);
        }

        public static StationName legacy(String name) {
            return new StationName(Map.of("default", name));
        }

        public String value(String locale) {
            return translations.getOrDefault(locale.toLowerCase(Locale.ROOT).replace('-', '_'),
                translations.getOrDefault("default", ""));
        }

        public String display(String locale) {
            String normalized = locale.toLowerCase(Locale.ROOT).replace('-', '_');
            String exact = translations.get(normalized);
            if (exact != null) return exact;
            int separator = normalized.indexOf('_');
            if (separator > 0) {
                String language = normalized.substring(0, separator);
                String match = translations.entrySet().stream()
                    .filter(entry -> entry.getKey().equals(language) || entry.getKey().startsWith(language + "_"))
                    .map(Map.Entry::getValue).findFirst().orElse(null);
                if (match != null) return match;
            }
            return translations.getOrDefault("default", translations.getOrDefault("en_us",
                translations.getOrDefault("zh_cn", translations.values().iterator().next())));
        }

        public boolean matches(String query) {
            return translations.values().stream().anyMatch(value -> value.toLowerCase(Locale.ROOT).contains(query));
        }

        public JsonObject json() {
            var result = new JsonObject();
            translations.forEach(result::addProperty);
            return result;
        }
    }

    static StationNameGroup read(boolean enabled, JsonObject pool) {
        var names = new ArrayList<StationName>();
        for (var entry : pool.getAsJsonArray("names")) {
            if (entry.isJsonPrimitive() && entry.getAsJsonPrimitive().isString()) {
                names.add(StationName.legacy(entry.getAsString()));
            } else if (entry.isJsonObject()) {
                var translations = new LinkedHashMap<String, String>();
                entry.getAsJsonObject().entrySet().forEach(value -> {
                    if (!value.getValue().isJsonPrimitive() || !value.getValue().getAsJsonPrimitive().isString()) {
                        throw new IllegalArgumentException("Expected localized station name strings");
                    }
                    translations.put(value.getKey(), value.getValue().getAsString());
                });
                names.add(new StationName(translations));
            } else {
                throw new IllegalArgumentException("Expected a station name string or translation object");
            }
        }
        return new StationNameGroup(enabled, names);
    }

    JsonArray jsonNames() {
        var list = new JsonArray();
        names.forEach(name -> {
            if (name.translations().size() == 1 && name.translations().containsKey("default")) {
                list.add(name.translations().get("default"));
            } else {
                list.add(name.json());
            }
        });
        return list;
    }
}
