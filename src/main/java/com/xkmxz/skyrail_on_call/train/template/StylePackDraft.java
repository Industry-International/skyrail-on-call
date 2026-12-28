package com.xkmxz.skyrail_on_call.train.template;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.resources.ResourceLocation;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

public final class StylePackDraft {
    public static final int MAX_CARRIAGES = StylePacks.MAX_CARRIAGES;
    private static final String SERIES = "blueprints/series.json";
    private static final String MANIFEST = "pack.json";
    private static final String STATION_NAMES = "station_names.json";
    private final Map<String, byte[]> files = new LinkedHashMap<>();
    private final JsonObject manifest;
    private final JsonObject definitions;

    private StylePackDraft(JsonObject manifest, JsonObject definitions) {
        this.manifest = manifest;
        this.definitions = definitions;
    }

    public static boolean validId(String id) {
        return id.matches("[a-z][a-z_]{0,63}");
    }

    public static StylePackDraft create(String id) {
        if (!validId(id)) throw new IllegalArgumentException();
        var manifest = new JsonObject();
        manifest.addProperty("format_version", 1);
        manifest.addProperty("id", id);
        var definitions = new JsonObject();
        definitions.add("series", new JsonArray());
        return new StylePackDraft(manifest, definitions);
    }

    public static StylePackDraft open(Path path) throws IOException {
        StylePacks.read(path);
        try (var zip = new ZipFile(path.toFile())) {
            var draft = new StylePackDraft(json(StylePacks.bytes(zip, MANIFEST)), json(StylePacks.bytes(zip, SERIES)));
            long size = 0;
            for (var entry : zip.stream().filter(entry -> !entry.isDirectory()).toList()) {
                var name = entry.getName();
                if (name.startsWith("/") || name.contains("\\") || name.contains(":")
                    || java.util.Arrays.stream(name.split("/")).anyMatch(segment -> segment.equals("..") || segment.equals("."))) {
                    throw new IOException("Invalid ZIP entry " + name);
                }
                byte[] contents = StylePacks.bytes(zip, name);
                size += contents.length;
                if (size > StylePacks.MAX_ARCHIVE_BYTES) throw new IOException("ZIP contents exceed size limit");
                draft.files.put(name, contents);
            }
            return draft;
        }
    }

    public String id() { return manifest.get("id").getAsString(); }
    public JsonArray series() { return definitions.getAsJsonArray("series"); }

    static StylePackDraft openDirectory(Path path) throws IOException {
        var entries = StylePacks.directoryEntries(path);
        if (!entries.containsKey(MANIFEST) || !entries.containsKey(SERIES)) throw new IOException("Incomplete pack " + path);
        var draft = new StylePackDraft(json(entries.get(MANIFEST)), json(entries.get(SERIES)));
        draft.files.putAll(entries);
        return draft;
    }

    void writeDirectory(Path target) throws IOException {
        var entries = entries();
        validate(entries);
        Files.createDirectories(target.getParent());
        Path stage = Files.createTempDirectory(target.getParent(), ".capture-");
        Path backup = target.resolveSibling("." + target.getFileName() + "-backup");
        try {
            for (var entry : entries.entrySet()) {
                Path file = stage.resolve(entry.getKey());
                Files.createDirectories(file.getParent());
                Files.write(file, entry.getValue());
            }
            recoverDirectory(target);
            boolean replacing = Files.exists(target, LinkOption.NOFOLLOW_LINKS);
            if (replacing) Files.move(target, backup, StandardCopyOption.ATOMIC_MOVE);
            try {
                Files.move(stage, target, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException failure) {
                if (replacing) {
                    try {
                        recoverDirectory(target);
                    } catch (IOException recoveryFailure) {
                        failure.addSuppressed(recoveryFailure);
                    }
                }
                throw failure;
            }
            recoverDirectory(target);
        } finally {
            deleteDirectory(stage);
        }
    }

    static void recoverDirectory(Path target) throws IOException {
        Path backup = target.resolveSibling("." + target.getFileName() + "-backup");
        if (!Files.isDirectory(backup, LinkOption.NOFOLLOW_LINKS)) return;
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) deleteDirectory(backup);
        else Files.move(backup, target, StandardCopyOption.ATOMIC_MOVE);
    }

    private static void deleteDirectory(Path directory) throws IOException {
        if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) return;
        try (var paths = Files.walk(directory)) {
            for (Path file : paths.sorted(java.util.Comparator.reverseOrder()).toList()) Files.deleteIfExists(file);
        }
    }

    byte[] blueprintBytes(String folder, String id) throws IOException {
        byte[] bytes = files.get("blueprints/" + folder + "/" + id + ".nbt");
        if (bytes == null) throw new IOException("Missing blueprint " + folder + "/" + id);
        return bytes;
    }

    void removeBlueprint(String folder, String id) {
        if (references(folder, id).isEmpty()) files.remove("blueprints/" + folder + "/" + id + ".nbt");
    }

    void writeDirectoryStationNames(Path directory) throws IOException {
        writeDirectoryEntry(directory, STATION_NAMES, files.get(STATION_NAMES));
        writeDirectoryEntry(directory, MANIFEST, encode(manifest));
        TrainTemplates.reloadStylePacks();
    }

    private static void writeDirectoryEntry(Path directory, String name, byte[] contents) throws IOException {
        Path stage = Files.createTempFile(directory, ".pack-", ".tmp");
        try {
            Files.write(stage, contents);
            Files.move(stage, directory.resolve(name), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(stage);
        }
    }

    public static List<Path> installed() throws IOException {
        Files.createDirectories(TrainTemplates.stylePackDirectory());
        try (var paths = Files.list(TrainTemplates.stylePackDirectory())) {
            return paths.filter(path -> Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))
                .filter(path -> path.getFileName().toString().endsWith(".zip")).sorted().toList();
        }
    }

    public Path installedTarget() throws IOException {
        for (var path : installed()) {
            try (var zip = new ZipFile(path.toFile())) {
                if (id().equals(json(StylePacks.bytes(zip, MANIFEST)).get("id").getAsString())) return path;
            } catch (IOException | RuntimeException invalid) {
                // A broken archive with a different filename does not identify this pack.
            }
        }
        return TrainTemplates.stylePackDirectory().resolve(id() + ".zip");
    }

    public List<String> blueprints(String folder) {
        String prefix = "blueprints/" + folder + "/";
        return files.keySet().stream().filter(path -> path.startsWith(prefix) && path.endsWith(".nbt"))
            .map(path -> path.substring(prefix.length(), path.length() - 4)).filter(StylePackDraft::validId).sorted().toList();
    }

    public boolean hasBlueprint(String folder, String id) { return blueprints(folder).contains(id); }

    public List<String> references(String folder, String id) {
        return series().asList().stream().map(com.google.gson.JsonElement::getAsJsonObject).filter(entry -> switch (folder) {
            case "heads" -> id.equals(blueprint(entry.get("head")));
            case "tails" -> id.equals(blueprint(entry.get("tail")));
            default -> entry.has("carriages") && entry.getAsJsonArray("carriages").asList().stream()
                .anyMatch(part -> id.equals(blueprint(part)));
        }).map(entry -> entry.get("id").getAsString()).toList();
    }

    public static String blueprint(com.google.gson.JsonElement part) {
        if (part == null) return "";
        return (part.isJsonObject() ? part.getAsJsonObject().get("blueprint") : part).getAsString();
    }

    public void putBlueprint(String folder, String id, Path source) throws IOException {
        if (!validId(id) || !List.of("heads", "carriages", "tails").contains(folder)) throw new IllegalArgumentException();
        TrainTemplates.readFile(source);
        byte[] contents;
        try (var input = Files.newInputStream(source, LinkOption.NOFOLLOW_LINKS)) {
            contents = input.readNBytes(StylePacks.MAX_ENTRY_BYTES + 1);
        }
        putBlueprint(folder, id, contents);
    }

    void putBlueprint(String folder, String id, byte[] contents) throws IOException {
        var entry = "blueprints/" + folder + "/" + id + ".nbt";
        long size = files.values().stream().mapToLong(bytes -> bytes.length).sum();
        if (files.containsKey(entry)) size -= files.get(entry).length;
        if (contents.length > StylePacks.MAX_ENTRY_BYTES || size + contents.length > StylePacks.MAX_ARCHIVE_BYTES
            || (!files.containsKey(entry) && files.size() >= StylePacks.MAX_ENTRIES - 2)) throw new IOException("ZIP size limit");
        files.put(entry, contents);
    }

    public String translation(String locale, String key) {
        var content = files.get("lang/" + locale + ".json");
        if (content == null) return "";
        var value = json(content).get(key);
        return value == null ? "" : value.getAsString();
    }

    public void translation(String locale, String key, String value) {
        String path = "lang/" + locale + ".json";
        var entries = files.containsKey(path) ? json(files.get(path)) : new JsonObject();
        if (value.isBlank()) entries.remove(key);
        else entries.addProperty(key, value);
        files.put(path, encode(entries));
    }

    public List<String> nameIds() {
        var names = files.get("train_names.json");
        return names == null ? List.of() : json(names).getAsJsonArray("names").asList().stream()
            .map(com.google.gson.JsonElement::getAsString).toList();
    }

    public void nameIds(List<String> ids) {
        var names = files.containsKey("train_names.json") ? json(files.get("train_names.json")) : new JsonObject();
        var list = new JsonArray();
        ids.forEach(list::add);
        names.add("names", list);
        files.put("train_names.json", encode(names));
    }

    StationNameGroup stationNames() {
        var pool = files.get(STATION_NAMES);
        boolean enabled = StylePacks.enabled(manifest, "use_station_names");
        return pool == null ? new StationNameGroup(enabled, List.of()) : StationNameGroup.read(enabled, json(pool));
    }

    void stationNames(StationNameGroup group) {
        var pool = files.containsKey(STATION_NAMES) ? json(files.get(STATION_NAMES)) : new JsonObject();
        pool.add("names", group.jsonNames());
        files.put(STATION_NAMES, encode(pool));
        manifest.addProperty("use_station_names", group.enabled());
    }

    public void refreshStationNames(Path installedPack) throws IOException {
        try (var zip = new ZipFile(installedPack.toFile())) {
            JsonObject current = json(StylePacks.bytes(zip, MANIFEST));
            if (!id().equals(current.get("id").getAsString())) {
                throw new IOException("The installed style pack ID changed");
            }
            var enabled = current.get("use_station_names");
            if (enabled == null) manifest.remove("use_station_names");
            else manifest.add("use_station_names", enabled);
            if (zip.getEntry(STATION_NAMES) == null) files.remove(STATION_NAMES);
            else files.put(STATION_NAMES, StylePacks.bytes(zip, STATION_NAMES));
        }
    }

    public record Inspection(Map<String, TrainSeries> available, Map<String, List<ResourceLocation>> missing) {}

    public Inspection inspect() throws IOException {
        var catalog = validate(entries());
        return new Inspection(catalog.series(), catalog.missingBlocks());
    }

    public StylePackDraft selected(Set<String> ids) throws IOException {
        var result = new StylePackDraft(manifest.deepCopy(), definitions.deepCopy());
        result.files.putAll(files);
        result.series().asList().removeIf(entry -> !ids.contains(entry.getAsJsonObject().get("id").getAsString()));
        if (result.series().size() != series().size()) {
            for (var folder : List.of("heads", "carriages", "tails")) {
                for (String name : blueprints(folder)) {
                    if (result.references(folder, name).isEmpty()) result.removeBlueprint(folder, name);
                }
            }
        }
        validate(result.entries());
        return result;
    }

    public void install() throws IOException {
        if (TrainTemplates.stylePackSources().containsKey(id())) throw new TemplateValidationException("duplicate_pack");
        write(installedTarget(), false, true);
    }

    public void merge(StylePackDraft source) throws IOException {
        var merged = new StylePackDraft(manifest.deepCopy(), definitions.deepCopy());
        merged.files.putAll(files);
        for (var entry : source.series()) {
            String key = entry.getAsJsonObject().get("id").getAsString();
            if (series().asList().stream().anyMatch(old -> old.getAsJsonObject().get("id").getAsString().equals(key))) {
                throw new IOException("Duplicate series: " + key);
            }
            merged.series().add(entry.deepCopy());
            for (String path : source.files.keySet()) {
                if (!path.startsWith("lang/") || !path.endsWith(".json")) continue;
                String locale = path.substring(5, path.length() - 5);
                String name = source.translation(locale, "series." + source.id() + "." + key);
                if (!name.isBlank()) merged.translation(locale, "series." + id() + "." + key, name);
            }
        }
        for (String folder : List.of("heads", "carriages", "tails")) {
            for (String name : source.blueprints(folder)) {
                if (source.references(folder, name).isEmpty()) continue;
                byte[] bytes = source.blueprintBytes(folder, name);
                if (hasBlueprint(folder, name) && !java.util.Arrays.equals(blueprintBytes(folder, name), bytes)) {
                    throw new IOException("Blueprint conflict: " + folder + "/" + name);
                }
                merged.putBlueprint(folder, name, bytes);
            }
        }
        validate(merged.entries());
        definitions.add("series", merged.series());
        files.putAll(merged.files);
    }

    public TrainSeries preview(JsonObject series) throws IOException {
        var document = new JsonObject();
        var list = new JsonArray();
        list.add(series);
        document.add("series", list);
        var pack = validate(entries(document));
        if (!pack.missingBlocks().isEmpty()) {
            throw new TemplateValidationException("missing_required_blocks",
                pack.missingBlocks().values().iterator().next().toString());
        }
        if (pack.series().isEmpty()) {
            throw new TemplateValidationException("missing_required_mods", RequiredMod.read(series).stream()
                .filter(mod -> !mod.installed()).map(RequiredMod::id).toList().toString());
        }
        return pack.series().values().iterator().next();
    }

    public void write(Path target, boolean replace, boolean install) throws IOException {
        var entries = entries();
        validate(entries);
        Files.createDirectories(target.toAbsolutePath().getParent());
        Path stage = Files.createTempFile(target.toAbsolutePath().getParent(), "train-pack-", ".tmp");
        try {
            try (var zip = new ZipOutputStream(Files.newOutputStream(stage))) {
                for (var entry : entries.entrySet()) {
                    zip.putNextEntry(new ZipEntry(entry.getKey()));
                    zip.write(entry.getValue());
                    zip.closeEntry();
                }
            }
            StylePacks.read(stage);
            if (replace) Files.move(stage, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            else Files.move(stage, target);
            if (install) TrainTemplates.reloadStylePacks();
        } finally {
            Files.deleteIfExists(stage);
        }
    }

    Map<String, byte[]> entries() { return entries(definitions); }

    private Map<String, byte[]> entries(JsonObject series) {
        var entries = new LinkedHashMap<>(files);
        entries.put(MANIFEST, encode(manifest));
        entries.put(SERIES, encode(series));
        return entries;
    }

    private static StylePacks.Catalog validate(Map<String, byte[]> entries) throws IOException {
        if (entries.size() > StylePacks.MAX_ENTRIES || entries.values().stream().anyMatch(bytes -> bytes.length > StylePacks.MAX_ENTRY_BYTES)
            || entries.values().stream().mapToLong(bytes -> bytes.length).sum() > StylePacks.MAX_ARCHIVE_BYTES) {
            throw new IOException("ZIP contents exceed size limit");
        }
        return StylePacks.read(List.copyOf(entries.keySet()), path -> {
            var entry = entries.get(path);
            if (entry == null) throw new IOException("Missing ZIP entry " + path);
            return entry;
        });
    }

    private static JsonObject json(byte[] bytes) {
        return JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8)).getAsJsonObject();
    }

    private static byte[] encode(JsonObject value) {
        return (new GsonBuilder().setPrettyPrinting().create().toJson(value) + "\n").getBytes(StandardCharsets.UTF_8);
    }
}
