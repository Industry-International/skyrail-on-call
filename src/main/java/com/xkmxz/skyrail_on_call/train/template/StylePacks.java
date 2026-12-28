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
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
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
    static final int MAX_CARRIAGES = 16;
    static final int MAX_ENTRIES = 512;
    static final int MAX_ENTRY_BYTES = 1024 * 1024;
    static final long MAX_ARCHIVE_BYTES = 32L * MAX_ENTRY_BYTES;
    private static final String KEYS = "skyrail_on_call.style_pack.";

    record Catalog(Map<String, TrainSeries> series, Map<String, Map<String, Map<String, String>>> languages,
                   Map<String, StationNameGroup> stationGroups, Map<String, Path> sources,
                   Map<String, List<ResourceLocation>> missingBlocks,
                   Map<String, List<RequiredMod>> requiredMods,
                   List<StationNameGroup.StationName> stationNames) {}

    static Catalog load(Path directory, Path imported) {
        Map<String, TrainSeries> series = new LinkedHashMap<>();
        Map<String, Map<String, Map<String, String>>> languages = new LinkedHashMap<>();
        var stationNames = new LinkedHashSet<StationNameGroup.StationName>();
        var stationGroups = new LinkedHashMap<String, StationNameGroup>();
        var sources = new LinkedHashMap<String, Path>();
        var missingBlocks = new LinkedHashMap<String, List<ResourceLocation>>();
        var requiredMods = new LinkedHashMap<String, List<RequiredMod>>();
        try {
            Files.createDirectories(directory);
            Files.createDirectories(imported);
            try (var archives = Files.list(directory)) {
                var paths = java.util.stream.Stream.concat(
                    Files.isRegularFile(imported.resolve("pack.json"), LinkOption.NOFOLLOW_LINKS)
                        ? java.util.stream.Stream.of(imported) : java.util.stream.Stream.empty(),
                    archives.filter(file -> Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS))
                        .filter(file -> file.toString().endsWith(".zip")).sorted());
                for (Path path : paths.toList()) {
                    try {
                        Catalog pack = Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)
                            ? readDirectory(path) : read(path);
                        if (pack.series().keySet().stream().anyMatch(series::containsKey)
                            || pack.languages().keySet().stream().anyMatch(languages::containsKey)) {
                            throw new IllegalArgumentException("Duplicate pack ID");
                        }
                        series.putAll(pack.series());
                        languages.putAll(pack.languages());
                        stationGroups.putAll(pack.stationGroups());
                        missingBlocks.putAll(pack.missingBlocks());
                        requiredMods.putAll(pack.requiredMods());
                        pack.stationGroups().keySet().forEach(id -> sources.put(id, path));
                        stationNames.addAll(pack.stationNames());
                    } catch (IOException | RuntimeException error) {
                        LogUtils.getLogger().warn("Could not load train style pack {}: {}", path, error.getMessage());
                    }
                }
            }
        } catch (IOException error) {
            LogUtils.getLogger().warn("Could not list train style packs in {}", directory, error);
        }
        return new Catalog(Collections.unmodifiableMap(series), Map.copyOf(languages),
            Collections.unmodifiableMap(stationGroups), Map.copyOf(sources),
            Collections.unmodifiableMap(missingBlocks), Map.copyOf(requiredMods), List.copyOf(stationNames));
    }

    static Catalog readDirectory(Path path) throws IOException {
        var entries = directoryEntries(path);
        return read(List.copyOf(entries.keySet()), name -> {
            byte[] bytes = entries.get(name);
            if (bytes == null) throw new IOException("Missing pack entry " + name);
            return bytes;
        });
    }

    static Map<String, byte[]> directoryEntries(Path path) throws IOException {
        if (!Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Invalid pack directory");
        var entries = new LinkedHashMap<String, byte[]>();
        long size = 0;
        try (var paths = Files.walk(path, 3)) {
            var files = paths.filter(file -> !Files.isDirectory(file, LinkOption.NOFOLLOW_LINKS))
                .limit(MAX_ENTRIES + 1L).toList();
            if (files.size() > MAX_ENTRIES) throw new IOException("Too many pack entries");
            for (Path file : files) {
                if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Invalid pack entry " + file);
                try (var input = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
                    byte[] bytes = input.readNBytes(MAX_ENTRY_BYTES + 1);
                    size += bytes.length;
                    if (bytes.length > MAX_ENTRY_BYTES || size > MAX_ARCHIVE_BYTES) {
                        throw new IOException("Pack contents exceed size limit");
                    }
                    entries.put(path.relativize(file).toString().replace(file.getFileSystem().getSeparator(), "/"), bytes);
                }
            }
        }
        return entries;
    }

    static Catalog read(Path path) throws IOException {
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || Files.size(path) > MAX_ARCHIVE_BYTES) {
            throw new IOException("Invalid ZIP file or size");
        }
        try (ZipFile zip = new ZipFile(path.toFile())) {
            if (zip.size() > MAX_ENTRIES || zip.stream().map(ZipEntry::getName).distinct().count() != zip.size()) {
                throw new IOException("Too many ZIP entries or duplicate paths");
            }
            return read(zip.stream().map(ZipEntry::getName).toList(), pathName -> bytes(zip, pathName));
        }
    }

    @FunctionalInterface
    interface Entries {
        byte[] read(String path) throws IOException;
    }

    static Catalog read(List<String> paths, Entries zip) throws IOException {
        JsonObject manifest = json(zip, "pack.json");
        if (integer(manifest.get("format_version")) != 1) {
            throw new IllegalArgumentException("Unsupported pack format_version");
        }
        String pack = id(manifest.get("id"));
        boolean useTrainNames = enabled(manifest, "use_train_names");
        boolean useStationNames = enabled(manifest, "use_station_names");
        Map<String, String> english = translations(paths, zip, "en_us", pack);
        Map<String, Map<String, String>> languages = new LinkedHashMap<>();
        languages.put("en_us", english);
        for (String name : paths) {
            if (name.matches("lang/[a-z0-9_]+\\.json") && !name.equals("lang/en_us.json")) {
                String locale = name.substring(5, name.length() - 5);
                languages.put(locale, translations(paths, zip, locale, pack));
            }
        }

        List<String> nameIds = new ArrayList<>();
        if (paths.contains("train_names.json")) {
            for (JsonElement name : json(zip, "train_names.json").getAsJsonArray("names")) {
                nameIds.add(id(name));
            }
        }
        var stationGroup = paths.contains("station_names.json")
            ? StationNameGroup.read(useStationNames, json(zip, "station_names.json"))
            : new StationNameGroup(useStationNames, List.of());
        var blueprints = new LinkedHashMap<String, TrainTemplate>();
        Map<String, TrainSeries> series = new LinkedHashMap<>();
        var missingBlocks = new LinkedHashMap<String, List<ResourceLocation>>();
        var declared = new LinkedHashSet<String>();
        var requiredMods = new LinkedHashMap<String, List<RequiredMod>>();
        for (JsonElement entry : json(zip, "blueprints/series.json").getAsJsonArray("series")) {
            JsonObject definition = entry.getAsJsonObject();
            String id = id(definition.get("id"));
            if (!declared.add(id)) throw new IllegalArgumentException("Duplicate series ID " + id);
            String fullId = pack + ":" + id;
            var mods = RequiredMod.read(definition);
            if (!mods.isEmpty()) requiredMods.put(fullId, mods);
            var missingMods = mods.stream().filter(mod -> !mod.installed()).map(RequiredMod::id).toList();
            var formation = new ArrayList<TrainSeries.CarriageRange>();
            var missing = new LinkedHashSet<ResourceLocation>();
            JsonElement head = definition.get("head");
            addPart(formation, missing, zip, blueprints, "heads", head, 1, 1, false);
            boolean split = head.isJsonObject() && head.getAsJsonObject().has("split");
            if (split) {
                addPart(formation, missing, zip, blueprints, "heads", head, 1, 1, true);
            }
            boolean hasTail = definition.has("tail");
            int maxCarriages = 1 + (split ? 1 : 0) + (hasTail ? 1 : 0);
            if (definition.has("carriages")) {
                for (JsonElement carriage : definition.getAsJsonArray("carriages")) {
                    int min = carriage.isJsonObject() ? integer(carriage.getAsJsonObject().get("min")) : 1;
                    int max = carriage.isJsonObject() ? integer(carriage.getAsJsonObject().get("max")) : 1;
                    if (min < 0 || max < min || max > MAX_CARRIAGES) {
                        throw new IllegalArgumentException("Invalid carriage range for " + id);
                    }
                    maxCarriages += max;
                    addPart(formation, missing, zip, blueprints, "carriages", carriage, min, max, false);
                }
            }
            if (hasTail) {
                addPart(formation, missing, zip, blueprints, "tails", definition.get("tail"), 1, 1, false);
            }
            if (maxCarriages > MAX_CARRIAGES) {
                throw new IllegalArgumentException("Series " + id + " exceeds " + MAX_CARRIAGES + " carriages");
            }
            if (!missing.isEmpty()) {
                var blocks = missing.stream().sorted().toList();
                missingBlocks.put(fullId, blocks);
                LogUtils.getLogger().warn("Train series {} is unavailable due to missing blocks: {}", fullId, blocks);
            }
            if (!missingMods.isEmpty()) {
                LogUtils.getLogger().warn("Train series {} is unavailable due to missing mods: {}", fullId, missingMods);
            }
            if (!missing.isEmpty() || !missingMods.isEmpty()) continue;
            String seriesKey = "series." + pack + "." + id;
            String fallback = english.getOrDefault(KEYS + seriesKey, id);
            Component seriesName = display(seriesKey, fallback);
            Component label = Component.empty().append(display("pack." + pack + ".name", english, pack))
                .append(" / ").append(seriesName);
            boolean hasSeriesName = languages.values().stream().anyMatch(values -> values.containsKey(KEYS + seriesKey));
            var names = !useTrainNames ? List.<Component>of()
                : hasSeriesName || nameIds.isEmpty() ? List.of(seriesName) : nameIds.stream().map(name -> {
                String key = "train_name." + pack + "." + name;
                return english.containsKey(KEYS + key) ? display(key, english, fallback)
                    : display(key, "%s", seriesName);
            }).toList();
            ClaimCost cost = claimCost(definition.get("claimCost"), fullId);
            series.put(fullId, new TrainSeries(fullId, label, List.copyOf(formation), names, cost));
        }
        if (declared.isEmpty()) {
            throw new IllegalArgumentException("No train series declared");
        }
        return new Catalog(series, Map.of(pack, Map.copyOf(languages)),
            Map.of(pack, stationGroup), Map.of(), Collections.unmodifiableMap(missingBlocks), Map.copyOf(requiredMods),
            useStationNames ? stationGroup.names() : List.of());
    }

    static boolean enabled(JsonObject manifest, String key) {
        JsonElement value = manifest.get(key);
        if (value == null) {
            return true;
        }
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isBoolean()) {
            throw new IllegalArgumentException(key + " must be a boolean");
        }
        return value.getAsBoolean();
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
        String[] parts = key.substring(KEYS.length()).split("\\.", 3);
        if (parts.length < 3) {
            return null;
        }
        var pack = catalog.languages().getOrDefault(parts[1], Map.of());
        String value = pack.getOrDefault(locale, Map.of()).get(key);
        if (value != null || !parts[1].equals("station_name")) {
            return value;
        }
        // Existing station entries can put the pack ID before the translation type.
        String stationKey = KEYS + "station_name." + parts[0] + "." + parts[2];
        return catalog.languages().getOrDefault(parts[0], Map.of()).getOrDefault(locale, Map.of()).get(stationKey);
    }

    private static Map<String, String> translations(List<String> paths, Entries zip, String locale, String pack) throws IOException {
        String path = "lang/" + locale + ".json";
        Map<String, String> values = new LinkedHashMap<>();
        if (paths.contains(path)) {
            String legacyStationPrefix = pack + ".station_name.";
            String stationPrefix = "station_name." + pack + ".";
            for (var entry : json(zip, path).entrySet()) {
                String key = entry.getKey();
                if (key.equals("pack." + pack + ".description")) {
                    String description = string(entry.getValue());
                    if (!description.isBlank() && description.length() <= 512) values.put(KEYS + key, description);
                } else if (key.equals("pack." + pack + ".name") || key.startsWith("series." + pack + ".")
                    || key.startsWith("train_name." + pack + ".")
                    || key.startsWith(stationPrefix)) {
                    values.put(KEYS + key, string(entry.getValue()).replace("%", "%%"));
                } else if (key.startsWith(legacyStationPrefix)) {
                    values.putIfAbsent(KEYS + stationPrefix + key.substring(legacyStationPrefix.length()),
                        string(entry.getValue()).replace("%", "%%"));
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

    private static void addPart(List<TrainSeries.CarriageRange> formation, Set<ResourceLocation> missing,
                                Entries zip, Map<String, TrainTemplate> cache, String folder,
                                JsonElement reference, int min, int max, boolean tender) throws IOException {
        try {
            formation.add(part(zip, cache, folder, reference, min, max, tender));
        } catch (BlueprintTemplate.MissingRequiredBlocks error) {
            missing.addAll(error.blocks);
        }
    }

    private static TrainSeries.CarriageRange part(Entries zip, Map<String, TrainTemplate> cache, String folder,
                                                  JsonElement reference, int min, int max, boolean tender) throws IOException {
        JsonObject options = reference != null && reference.isJsonObject() ? reference.getAsJsonObject() : null;
        String id = id(options == null ? reference : options.get("blueprint"));
        String path = "blueprints/" + folder + "/" + id + ".nbt";
        String frontName = options != null && options.has("front") ? string(options.get("front")) : "";
        Direction front = Direction.byName(frontName);
        if (!frontName.isEmpty() && (front == null || !front.getAxis().isHorizontal())) {
            throw new IllegalArgumentException("Invalid front for " + path);
        }
        int split = options != null && options.has("split") ? integer(options.get("split")) : -1;
        if (split != -1 && (!folder.equals("heads") || front == null || split < 1 || split >= 64)) {
            throw new IllegalArgumentException("Invalid split for " + path);
        }
        String key = path + ":" + frontName + ":" + split + ":" + tender;
        TrainTemplate template = cache.get(key);
        if (template == null) {
            if (cache.size() >= 64) {
                throw new IllegalArgumentException("Too many blueprint variants");
            }
            try {
                var root = NbtIo.readCompressed(new ByteArrayInputStream(zip.read(path)), NbtAccounter.create(8L * MAX_ENTRY_BYTES));
                if (split != -1) {
                    int axis = front.getAxis() == Direction.Axis.X ? 0 : 2;
                    boolean keepLower = (front.getAxisDirection() == Direction.AxisDirection.NEGATIVE) != tender;
                    var blocks = root.getList("blocks", net.minecraft.nbt.Tag.TAG_COMPOUND);
                    blocks.removeIf(tag -> {
                        var pos = ((net.minecraft.nbt.CompoundTag) tag).getList("pos", net.minecraft.nbt.Tag.TAG_INT);
                        return (pos.getInt(axis) < split) != keepLower;
                    });
                }
                template = BlueprintTemplate.read(id, root, front, folder.equals("heads") && !tender, true).template();
            } catch (BlueprintTemplate.MissingRequiredBlocks error) {
                throw error;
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

    static String string(JsonElement value) {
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

    private static JsonObject json(Entries zip, String path) throws IOException {
        return JsonParser.parseString(new String(zip.read(path), StandardCharsets.UTF_8)).getAsJsonObject();
    }

    static byte[] bytes(ZipFile zip, String path) throws IOException {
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
