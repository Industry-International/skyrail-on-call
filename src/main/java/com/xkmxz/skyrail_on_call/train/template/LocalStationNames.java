package com.xkmxz.skyrail_on_call.train.template;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;

final class LocalStationNames {
    private static final StationNameGroup EMPTY = new StationNameGroup(true, List.of());
    private static volatile StationNameGroup cached;

    static StationNameGroup current() {
        StationNameGroup group = cached;
        return group == null ? load() : group;
    }

    private static synchronized StationNameGroup load() {
        if (cached == null) {
            try {
                cached = read();
            } catch (IOException | RuntimeException error) {
                LogUtils.getLogger().warn("Could not read local station names", error);
                cached = EMPTY;
            }
        }
        return cached;
    }

    static StationNameGroup read() throws IOException {
        try (var reader = Files.newBufferedReader(file())) {
            JsonObject document = JsonParser.parseReader(reader).getAsJsonObject();
            return StationNameGroup.read(StylePacks.enabled(document, "enabled"), document);
        } catch (NoSuchFileException missing) {
            return EMPTY;
        }
    }

    static synchronized void save(StationNameGroup expected, StationNameGroup group) throws IOException {
        if (!read().equals(expected)) {
            throw new IOException("Local station names changed on disk");
        }
        var document = new JsonObject();
        document.addProperty("enabled", group.enabled());
        document.add("names", group.jsonNames());
        Path target = file();
        Files.createDirectories(target.getParent());
        Path stage = Files.createTempFile(target.getParent(), "station-names-", ".tmp");
        try {
            var gson = new GsonBuilder().setPrettyPrinting().create();
            Files.writeString(stage, gson.toJson(document) + "\n");
            Files.move(stage, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            cached = group;
        } finally {
            Files.deleteIfExists(stage);
        }
    }

    private static Path file() {
        return TrainTemplates.directory().resolveSibling("station_names.json");
    }

    private LocalStationNames() {}
}
