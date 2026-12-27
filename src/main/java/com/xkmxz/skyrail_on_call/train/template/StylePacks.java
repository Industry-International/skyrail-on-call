package com.xkmxz.skyrail_on_call.train.template;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.logging.LogUtils;
import com.xkmxz.skyrail_on_call.train.state.ClaimCost;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipFile;
import javax.annotation.Nullable;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Items;

final class StylePacks {
    private static final int MAX_CARRIAGES = 16;
    private static final int MAX_ENTRIES = 512;
    private static final int MAX_ENTRY_BYTES = 1024 * 1024;
    private static final long MAX_ARCHIVE_BYTES = 32L * MAX_ENTRY_BYTES;
    private static final String KEYS = "skyrail_on_call.style_pack.";

    record Catalog(Map<String, TrainSeries> series, Map<String, Map<String, Map<String, String>>> languages) {}

    static Catalog load(Path directory) {
        Map<String, TrainSeries> series = new LinkedHashMap<>();
        Map<String, Map<String, Map<String, String>>> languages = new LinkedHashMap<>();
        try {
            Files.createDirectories(directory);
            try (var paths = Files.list(directory)) {
                for (Path path : paths.filter(file -> file.toString().endsWith(".zip")).sorted().toList()) {
                    try {
                        Catalog pack = read(path);
                        if (pack.series().keySet().stream().anyMatch(series::containsKey)
                            || pack.languages().keySet().stream().anyMatch(languages::containsKey)) {
                            throw new IllegalArgumentException("Duplicate pack ID");
                        }
                        series.putAll(pack.series());
                        languages.putAll(pack.languages());
                    } catch (IOException | RuntimeException error) {
                        LogUtils.getLogger().warn("Could not load train style pack {}: {}", path, error.getMessage());
                    }
                }
            }
        } catch (IOException error) {
            LogUtils.getLogger().warn("Could not list train style packs in {}", directory, error);
        }
        return new Catalog(java.util.Collections.unmodifiableMap(series), Map.copyOf(languages));
    }

    static Catalog read(Path path) throws IOException {
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || Files.size(path) > MAX_ARCHIVE_BYTES) {
            throw new IOException("Invalid ZIP file or size");
        }
        try (ZipFile zip = new ZipFile(path.toFile())) {
            if (zip.size() > MAX_ENTRIES || zip.stream().map(entry -> entry.getName()).distinct().count() != zip.size()) {
                throw new IOException("Too many ZIP entries or duplicate paths");
            }
            JsonObject manifest = json(zip, "pack.json");
            if (integer(manifest.get("format_version")) != 1) {
                throw new IllegalArgumentException("Unsupported pack format_version");
            }
            String pack = id(manifest.get("id"));
            Map<String, String> english = translations(zip, "en_us", pack);
            Map<String, Map<String, String>> languages = new LinkedHashMap<>();
            languages.put("en_us", english);
            for (var entry : zip.stream().toList()) {
                String name = entry.getName();
                if (name.matches("lang/[a-z0-9_]+\\.json") && !name.equals("lang/en_us.json")) {
                    String locale = name.substring(5, name.length() - 5);
                    languages.put(locale, translations(zip, locale, pack));
                }
            }

            List<String> nameIds = new ArrayList<>();
            if (zip.getEntry("train_names.json") != null) {
                for (JsonElement name : json(zip, "train_names.json").getAsJsonArray("names")) {
                    nameIds.add(id(name));
                }
            }
            var blueprints = new LinkedHashMap<String, TrainTemplate>();
            Map<String, TrainSeries> series = new LinkedHashMap<>();
            for (JsonElement entry : json(zip, "blueprints/series.json").getAsJsonArray("series")) {
                JsonObject definition = entry.getAsJsonObject();
                String id = id(definition.get("id"));
                var formation = new ArrayList<TrainSeries.CarriageRange>();
                formation.add(part(zip, blueprints, "heads", definition.get("head"), 1, 1));
                if (definition.has("carriages")) {
                    for (JsonElement carriage : definition.getAsJsonArray("carriages")) {
                        int min = carriage.isJsonObject() ? integer(carriage.getAsJsonObject().get("min")) : 1;
                        int max = carriage.isJsonObject() ? integer(carriage.getAsJsonObject().get("max")) : 1;
                        if (min < 0 || max < min || max > MAX_CARRIAGES) {
                            throw new IllegalArgumentException("Invalid carriage range for " + id);
                        }
                        formation.add(part(zip, blueprints, "carriages", carriage, min, max));
                    }
                }
                if (definition.has("tail")) {
                    formation.add(part(zip, blueprints, "tails", definition.get("tail"), 1, 1));
                }
                if (formation.stream().mapToInt(TrainSeries.CarriageRange::max).sum() > MAX_CARRIAGES) {
                    throw new IllegalArgumentException("Series " + id + " exceeds " + MAX_CARRIAGES + " carriages");
                }
                String seriesKey = "series." + pack + "." + id;
                String fallback = english.getOrDefault(KEYS + seriesKey, id);
                Component seriesName = display(seriesKey, fallback);
                Component label = Component.empty().append(display("pack." + pack + ".name", english, pack))
                    .append(" / ").append(seriesName);
                var names = nameIds.isEmpty() ? List.of(seriesName) : nameIds.stream().map(name -> {
                    String key = "train_name." + pack + "." + name;
                    return english.containsKey(KEYS + key) ? display(key, english, fallback)
                        : display(key, "%s", seriesName);
                }).toList();
                String fullId = pack + ":" + id;
                ClaimCost cost = claimCost(definition.get("claimCost"), fullId);
                if (series.putIfAbsent(fullId, new TrainSeries(fullId, label, List.copyOf(formation), names, cost)) != null) {
                    throw new IllegalArgumentException("Duplicate series ID " + id);
                }
            }
            if (series.isEmpty()) {
                throw new IllegalArgumentException("No train series declared");
            }
            return new Catalog(series, Map.of(pack, Map.copyOf(languages)));
        }
    }

    @Nullable
    static ClaimCost claimCost(@Nullable JsonElement value, String series) {
        if (value == null) return null;
        if (!value.isJsonObject()) throw new TemplateValidationException("claim_cost_object", series);
        JsonObject cost = value.getAsJsonObject();
        ResourceLocation id;
        try {
            String itemId = string(cost.get("item"));
            id = itemId.contains(":") ? ResourceLocation.tryParse(itemId) : null;
        } catch (IllegalArgumentException invalid) {
            throw new TemplateValidationException("claim_cost_item", series);
        }
        if (id == null || !BuiltInRegistries.ITEM.containsKey(id) || BuiltInRegistries.ITEM.get(id) == Items.AIR) {
            throw new TemplateValidationException("claim_cost_item", series);
        }
        var item = BuiltInRegistries.ITEM.get(id);
        int max = item.getDefaultMaxStackSize() * ClaimCost.MAX_PAYMENT_SLOTS;
        int count;
        try {
            count = integer(cost.get("count"));
        } catch (IllegalArgumentException invalid) {
            throw new TemplateValidationException("claim_cost_count", series, max);
        }
        if (count < 1 || count > max) throw new TemplateValidationException("claim_cost_count", series, max);
        return new ClaimCost(item, count);
    }

    @Nullable
    static String translation(Catalog catalog, String locale, String key) {
        if (!key.startsWith(KEYS)) {
            return null;
        }
        String[] parts = key.substring(KEYS.length()).split("\\.");
        if (parts.length < 3) {
            return null;
        }
        var pack = catalog.languages().get(parts[1]);
        return pack == null ? null : pack.getOrDefault(locale, Map.of()).get(key);
    }

    private static Map<String, String> translations(ZipFile zip, String locale, String pack) throws IOException {
        String path = "lang/" + locale + ".json";
        Map<String, String> values = new LinkedHashMap<>();
        if (zip.getEntry(path) != null) {
            for (var entry : json(zip, path).entrySet()) {
                String key = entry.getKey();
                if (key.equals("pack." + pack + ".name") || key.startsWith("series." + pack + ".")
                    || key.startsWith("train_name." + pack + ".")) {
                    values.put(KEYS + key, string(entry.getValue()).replace("%", "%%"));
                }
            }
        }
        return Map.copyOf(values);
    }

    private static Component display(String key, Map<String, String> english, String fallback) {
        return display(key, english.getOrDefault(KEYS + key, fallback));
    }

    private static Component display(String key, String fallback, Object... args) {
        return Component.translatableWithFallback(KEYS + key, fallback, args);
    }

    private static TrainSeries.CarriageRange part(ZipFile zip, Map<String, TrainTemplate> cache, String folder,
                                                  JsonElement reference, int min, int max) throws IOException {
        JsonObject options = reference != null && reference.isJsonObject() ? reference.getAsJsonObject() : null;
        String id = id(options == null ? reference : options.get("blueprint"));
        String path = "blueprints/" + folder + "/" + id + ".nbt";
        String frontName = options != null && options.has("front") ? string(options.get("front")) : "";
        Direction front = Direction.byName(frontName);
        if (!frontName.isEmpty() && (front == null || !front.getAxis().isHorizontal())) {
            throw new IllegalArgumentException("Invalid front for " + path);
        }
        String key = path + ":" + frontName;
        TrainTemplate template = cache.get(key);
        if (template == null) {
            if (cache.size() >= 64) {
                throw new IllegalArgumentException("Too many blueprint variants");
            }
            try {
                var root = NbtIo.readCompressed(new ByteArrayInputStream(bytes(zip, path)), NbtAccounter.create(8L * MAX_ENTRY_BYTES));
                if (front == null && root.contains("SkyrailFront")) {
                    front = Direction.byName(root.getString("SkyrailFront"));
                    if (front == null || !front.getAxis().isHorizontal()) {
                        throw new TemplateValidationException("stored_front");
                    }
                }
                template = BlueprintTemplate.read(id, root, front, folder.equals("heads"), true).template();
            } catch (IOException | RuntimeException error) {
                throw new IOException(path + ": " + error.getMessage(), error);
            }
            cache.put(key, template);
        }
        return new TrainSeries.CarriageRange(template, min, max, folder.equals("tails"));
    }

    private static String id(JsonElement element) {
        String id = string(element);
        if (!id.matches("[a-z][a-z_]{0,63}")) {
            throw new IllegalArgumentException("Invalid English ID: " + id);
        }
        return id;
    }

    private static String string(JsonElement value) {
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
            throw new IllegalArgumentException("Expected a string");
        }
        return value.getAsString();
    }

    private static int integer(JsonElement value) {
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()
            || !value.getAsString().matches("-?[0-9]+")) {
            throw new IllegalArgumentException("Expected an integer");
        }
        return Integer.parseInt(value.getAsString());
    }

    private static JsonObject json(ZipFile zip, String path) throws IOException {
        return JsonParser.parseString(new String(bytes(zip, path), StandardCharsets.UTF_8)).getAsJsonObject();
    }

    private static byte[] bytes(ZipFile zip, String path) throws IOException {
        var entry = zip.getEntry(path);
        if (entry == null || entry.isDirectory() || entry.getSize() > MAX_ENTRY_BYTES) {
            throw new IOException("Missing or oversized ZIP entry " + path);
        }
        try (var input = zip.getInputStream(entry)) {
            byte[] bytes = input.readNBytes(MAX_ENTRY_BYTES + 1);
            if (bytes.length > MAX_ENTRY_BYTES) {
                throw new IOException("Oversized ZIP entry " + path);
            }
            return bytes;
        }
    }

    private StylePacks() {}
}
