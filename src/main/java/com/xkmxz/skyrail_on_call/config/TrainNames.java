package com.xkmxz.skyrail_on_call.config;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.logging.LogUtils;
import com.xkmxz.skyrail_on_call.Skyrail_on_call;
import net.minecraft.network.chat.Component;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.event.server.ServerStartingEvent;
import org.slf4j.Logger;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;

import static java.nio.file.StandardOpenOption.CREATE_NEW;
import static java.nio.file.StandardOpenOption.WRITE;

public final class TrainNames {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final String DEFAULT_JSON = """
        {
          "names": [
            {"translate": "skyrail_on_call.train.name.cloud_shuttle"},
            {"translate": "skyrail_on_call.train.name.floating_cloud", "color": "gold", "bold": true},
            {"translate": "skyrail_on_call.train.name.riding_the_wind", "color": "#55C9DE"}
          ]
        }
        """;

    private static final List<JsonObject> SEARCH_LANGUAGES = List.of(readLanguage("en_us"), readLanguage("zh_cn"));
    private static List<Component> names = List.of();

    private TrainNames() {}

    private static Path file() {
        return FMLPaths.CONFIGDIR.get().resolve(Skyrail_on_call.ID).resolve("train_names.json");
    }

    public static JsonArray readEntries() throws IOException {
        if (!Files.exists(file())) return JsonParser.parseString(DEFAULT_JSON).getAsJsonObject().getAsJsonArray("names");
        return JsonParser.parseString(Files.readString(file())).getAsJsonObject().getAsJsonArray("names");
    }

    public static Component parseName(JsonElement entry, RegistryAccess registries) {
        Component name;
        if (entry.isJsonPrimitive() && entry.getAsJsonPrimitive().isString()) {
            name = Component.literal(entry.getAsString());
        } else if (entry.isJsonObject()) {
            name = Component.Serializer.fromJson(entry, registries);
        } else {
            throw new IllegalArgumentException("Invalid train name");
        }
        if (name == null || name.getString().isBlank()) throw new IllegalArgumentException("Empty train name");
        return name;
    }

    public static void saveEntries(JsonArray entries, RegistryAccess registries) throws IOException {
        for (JsonElement entry : entries) parseName(entry, registries);
        var root = new JsonObject();
        root.add("names", entries);
        Path file = file();
        Files.createDirectories(file.getParent());
        Path staging = Files.createTempFile(file.getParent(), "train-names-", ".tmp");
        try {
            Files.writeString(staging, new com.google.gson.GsonBuilder().setPrettyPrinting().create().toJson(root) + "\n");
            Files.move(staging, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(staging);
        }
    }

    public static void load(ServerStartingEvent event) {
        Path file = file();
        names = List.of();
        try {
            Files.createDirectories(file.getParent());
            try {
                Files.writeString(file, DEFAULT_JSON, CREATE_NEW, WRITE);
            } catch (FileAlreadyExistsException ignored) {
                // Keep the instance's existing name pool.
            }

            JsonArray entries = JsonParser.parseString(Files.readString(file)).getAsJsonObject().getAsJsonArray("names");
            if (entries == null) {
                LOGGER.warn("Missing names array in {}", file);
                return;
            }

            List<Component> loaded = new ArrayList<>();
            for (int index = 0; index < entries.size(); index++) {
                JsonElement entry = entries.get(index);
                try {
                    loaded.add(parseName(entry, event.getServer().registryAccess()));
                } catch (RuntimeException exception) {
                    LOGGER.warn("Invalid train name at names[{}] in {}", index, file, exception);
                }
            }
            names = List.copyOf(loaded);
            if (names.isEmpty()) {
                LOGGER.warn("No usable train names in {}; using the default train name", file);
            }
        } catch (IOException | RuntimeException exception) {
            LOGGER.warn("Could not load train names from {}; using the default train name", file, exception);
        }
    }

    public static boolean matches(Component name, String query) {
        if (name.getString().toLowerCase(Locale.ROOT).contains(query)) {
            return true;
        }
        if (name.getContents() instanceof TranslatableContents translated) {
            String key = translated.getKey();
            return SEARCH_LANGUAGES.stream().anyMatch(language -> {
                JsonElement value = language.get(key);
                return value != null && value.getAsString().toLowerCase(Locale.ROOT).contains(query);
            });
        }
        return false;
    }

    private static JsonObject readLanguage(String locale) {
        String path = "/assets/" + Skyrail_on_call.ID + "/lang/" + locale + ".json";
        try (var input = TrainNames.class.getResourceAsStream(path)) {
            if (input != null) {
                return JsonParser.parseReader(new InputStreamReader(input, StandardCharsets.UTF_8)).getAsJsonObject();
            }
            LOGGER.warn("Missing bundled language file {}", path);
        } catch (IOException | RuntimeException error) {
            LOGGER.warn("Could not load bundled language file {}", path, error);
        }
        return new JsonObject();
    }

    public static Component randomName() {
        if (names.isEmpty()) {
            return Component.translatable("skyrail_on_call.train");
        }
        return names.get(ThreadLocalRandom.current().nextInt(names.size())).copy();
    }
}
