package com.xkmxz.skyrail_on_call.config;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.mojang.logging.LogUtils;
import com.xkmxz.skyrail_on_call.Skyrail_on_call;
import net.minecraft.network.chat.Component;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.event.server.ServerStartingEvent;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

import static java.nio.file.StandardOpenOption.CREATE_NEW;
import static java.nio.file.StandardOpenOption.WRITE;

public final class TrainNames {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final String DEFAULT_JSON = """
        {
          "names": [
            "云海接驳车",
            {"text": "浮云号", "color": "gold", "bold": true},
            {"text": "乘风号", "color": "#55C9DE"}
          ]
        }
        """;

    private static List<Component> names = List.of();

    private TrainNames() {}

    public static void load(ServerStartingEvent event) {
        Path file = FMLPaths.CONFIGDIR.get().resolve(Skyrail_on_call.ID).resolve("train_names.json");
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
                    Component name;
                    if (entry.isJsonPrimitive() && entry.getAsJsonPrimitive().isString()) {
                        name = Component.literal(entry.getAsString());
                    } else if (entry.isJsonObject()) {
                        name = Component.Serializer.fromJson(entry, event.getServer().registryAccess());
                    } else {
                        LOGGER.warn("Expected a string or text component at names[{}] in {}", index, file);
                        continue;
                    }
                    if (name == null || name.getString().isBlank()) {
                        LOGGER.warn("Empty train name at names[{}] in {}", index, file);
                        continue;
                    }
                    loaded.add(name);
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

    public static Component randomName() {
        if (names.isEmpty()) {
            return Component.translatable("skyrail_on_call.train");
        }
        return names.get(ThreadLocalRandom.current().nextInt(names.size())).copy();
    }
}
