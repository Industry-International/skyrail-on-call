package com.xkmxz.skyrail_on_call.config;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.logging.LogUtils;
import com.xkmxz.skyrail_on_call.Skyrail_on_call;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.slf4j.Logger;

final class BundledLanguages {
    private static final Logger LOGGER = LogUtils.getLogger();
    static final List<JsonObject> ALL = List.of(readLanguage("zh_cn"), readLanguage("en_us"));

    private BundledLanguages() {}

    static String[] comments(String key) {
        var lines = ALL.stream()
            .map(language -> language.get(key))
            .filter(value -> value != null && value.isJsonPrimitive())
            .map(JsonElement::getAsString)
            .filter(line -> !line.isBlank())
            .toArray(String[]::new);
        return lines.length == 0 ? new String[] {key} : lines;
    }

    private static JsonObject readLanguage(String locale) {
        String path = "/assets/" + Skyrail_on_call.ID + "/lang/" + locale + ".json";
        try (var input = BundledLanguages.class.getResourceAsStream(path)) {
            if (input != null) {
                return JsonParser.parseReader(new InputStreamReader(input, StandardCharsets.UTF_8)).getAsJsonObject();
            }
            LOGGER.warn("Missing bundled language file {}", path);
        } catch (IOException | RuntimeException error) {
            LOGGER.warn("Could not load bundled language file {}", path, error);
        }
        return new JsonObject();
    }
}
