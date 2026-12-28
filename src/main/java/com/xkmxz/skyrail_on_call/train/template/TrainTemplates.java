package com.xkmxz.skyrail_on_call.train.template;

import com.google.gson.JsonObject;
import com.mojang.logging.LogUtils;
import com.xkmxz.skyrail_on_call.Skyrail_on_call;
import com.xkmxz.skyrail_on_call.config.Config;
import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.List;
import java.util.TreeSet;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.network.chat.Component;
import net.neoforged.fml.loading.FMLPaths;
import org.slf4j.Logger;

public final class TrainTemplates {
    public static final String DEFAULT_ID = "default";
    public static final String EXAMPLE_SERIES = CapturedTemplates.TEMPORARY_PACK + ":" + DEFAULT_ID;
    private static final String EXTENSION = ".nbt";
    private static final String RESOURCE_DIRECTORY = "/data/" + Skyrail_on_call.ID + "/train_templates/";
    private static final String EXAMPLE_PACK = "cloud_shuttle.zip";
    private static final String CAT_TRAIN_PACK = "cat_train.zip";
    private static final String LAOKUN_WHITE_PACK = "laokun_white.zip";

    private static final long MAX_FILE_BYTES = 1024 * 1024;
    private static final long MAX_NBT_BYTES = 8 * MAX_FILE_BYTES;
    private static final Logger LOGGER = LogUtils.getLogger();

    private static volatile StylePacks.Catalog stylePacks;

    public record Preview(TrainTemplate template, Direction front, int seats, BlockPos dimensions) {}

    static Path directory() {
        return FMLPaths.CONFIGDIR.get().resolve(Skyrail_on_call.ID).resolve("train_templates");
    }

    public static Path importedDirectory() {
        return directory().resolve("imported");
    }

    public static Path singleBlueprintDirectory() {
        return directory().resolve("single_blueprints");
    }

    public static void installDefault() {
        try {
            CapturedTemplates.installTemporaryPack();
        } catch (IOException | RuntimeException error) {
            LOGGER.warn("Could not initialize temporary train style pack", error);
        }
        installBundled(stylePackDirectory().resolve(EXAMPLE_PACK), EXAMPLE_PACK);
        installBundled(stylePackDirectory().resolve(CAT_TRAIN_PACK), CAT_TRAIN_PACK);
        installBundled(stylePackDirectory().resolve(LAOKUN_WHITE_PACK), LAOKUN_WHITE_PACK);
    }

    public static Path stylePackDirectory() {
        return directory().resolve("style_packs");
    }

    private static void installBundled(Path target, String resource) {
        Path parent = target.getParent();
        String filename = target.getFileName().toString();
        try {
            Files.createDirectories(parent);
            if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
                return;
            }
            try (var input = TrainTemplates.class.getResourceAsStream(RESOURCE_DIRECTORY + resource)) {
                if (input == null) {
                    throw new IOException("Missing bundled resource " + resource);
                }
                Path staging = Files.createTempFile(parent, filename + "-", ".tmp");
                try {
                    Files.copy(input, staging, StandardCopyOption.REPLACE_EXISTING);
                    Files.move(staging, target);
                } finally {
                    Files.deleteIfExists(staging);
                }
            }
        } catch (FileAlreadyExistsException ignored) {
            // 另一个实例已写入默认模板。
        } catch (IOException error) {
            LOGGER.warn("Could not install bundled train template resource {}", target, error);
        }
    }

    public static boolean validId(Object value) {
        return value instanceof String id && id.matches("[a-z0-9][a-z0-9_-]{0,63}");
    }

    public static boolean validSelection(Object value) {
        return validId(value) || value instanceof String id && id.matches("[a-z][a-z_]{0,63}:[a-z][a-z_]{0,63}");
    }

    private static synchronized StylePacks.Catalog stylePacks() {
        if (stylePacks == null) {
            stylePacks = StylePacks.load(stylePackDirectory(), importedDirectory());
        }
        return stylePacks;
    }

    @Nullable
    public static TrainSeries series(String id) {
        return stylePacks().series().get(id);
    }

    public static java.util.Set<String> seriesIds() {
        return stylePacks().series().keySet();
    }

    public static Map<String, Path> stylePackSources() {
        return stylePacks().sources();
    }

    public static Map<String, List<net.minecraft.resources.ResourceLocation>> missingSeriesBlocks() {
        return stylePacks().missingBlocks();
    }

    public static List<RequiredMod> requiredMods(String series) {
        return stylePacks().requiredMods().getOrDefault(series, List.of());
    }

    public static java.util.Set<String> unavailableSeries() {
        var catalog = stylePacks();
        var ids = new java.util.LinkedHashSet<>(catalog.missingBlocks().keySet());
        catalog.requiredMods().forEach((id, mods) -> {
            if (mods.stream().anyMatch(mod -> !mod.installed())) ids.add(id);
        });
        return ids;
    }

    public static String packDescription(String pack, String locale) {
        String key = "skyrail_on_call.style_pack.pack." + pack + ".description";
        String value = styleTranslation(locale, key);
        if (value == null) value = styleTranslation("en_us", key);
        return value == null ? "" : value;
    }

    public static List<StationNameGroup.StationName> stationNames() {
        var packNames = stylePacks().stationNames();
        var local = LocalStationNames.current();
        if (!local.enabled() || local.names().isEmpty()) {
            return packNames;
        }
        var combined = new LinkedHashSet<>(packNames);
        combined.addAll(local.names());
        return List.copyOf(combined);
    }

    public static Map<String, StationNameGroup> stationNameGroups() throws IOException {
        var groups = new LinkedHashMap<>(stylePacks().stationGroups());
        groups.put("", LocalStationNames.read());
        return groups;
    }

    public static synchronized void saveStationNameGroup(String id, StationNameGroup expected, StationNameGroup group)
        throws IOException {
        if (id.isEmpty()) {
            LocalStationNames.save(expected, group);
            return;
        }
        Path source = stylePacks().sources().get(id);
        if (source == null) {
            throw new IOException("The style pack is no longer installed: " + id);
        }
        boolean directory = Files.isDirectory(source, LinkOption.NOFOLLOW_LINKS);
        var draft = directory ? StylePackDraft.openDirectory(source) : StylePackDraft.open(source);
        if (!id.equals(draft.id()) || !expected.equals(draft.stationNames())) {
            throw new IOException("The style pack station names changed on disk: " + id);
        }
        draft.stationNames(group);
        if (directory) draft.writeDirectoryStationNames(source);
        else draft.write(source, true, true);
    }

    public static boolean validStationName(String name) {
        return !name.isBlank() && name.codePointCount(0, name.length()) <= 64
            && name.codePoints().noneMatch(Character::isISOControl);
    }

    @Nullable
    public static String styleTranslation(String locale, String key) {
        return key.startsWith("skyrail_on_call.style_pack.") ? StylePacks.translation(stylePacks(), locale, key) : null;
    }

    public static Preview importBlueprint(String file, Direction front) throws IOException {
        String id = file.endsWith(EXTENSION) ? file.substring(0, file.length() - EXTENSION.length()) : file;
        if (!validId(id) || DEFAULT_ID.equals(id)) {
            throw new TemplateValidationException("filename");
        }
        return importBlueprint(directory().resolve(id + EXTENSION), id, front);
    }

    public static Preview previewBlueprint(Path file, String id, @Nullable Direction front) throws IOException {
        return BlueprintTemplate.read(id, readFile(file), front);
    }

    public static Preview importBlueprint(Path file, String id, @Nullable Direction front) throws IOException {
        return importBlueprint(file, id, front, true);
    }

    public static void importNewBlueprint(Path file, String id, @Nullable Direction front) throws IOException {
        importBlueprint(file, id, front, false);
    }

    private static Preview importBlueprint(Path file, String id, @Nullable Direction front, boolean replace) throws IOException {
        return writeBlueprint(file, id, front, replace, false, null);
    }

    static synchronized Preview writeBlueprint(Path file, String id, @Nullable Direction front, boolean replace,
                                                boolean editing, @Nullable JsonObject cost) throws IOException {
        if (!validId(id) || (DEFAULT_ID.equals(id) && !(editing && replace))) throw new TemplateValidationException("filename");
        Path imported = singleBlueprintDirectory();
        Files.createDirectories(imported);
        Path target = imported.resolve(id + EXTENSION);
        Path direction = imported.resolve(id + ".front");
        Path staging = Files.createTempFile(imported, id + "-", ".tmp");
        try {
            if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
                throw new TemplateValidationException("missing_file", file.getFileName().toString());
            }
            try (var input = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
                Files.write(staging, input.readNBytes((int) MAX_FILE_BYTES + 1));
            }
            Preview preview = BlueprintTemplate.read(id, readFile(staging), front);
            if (editing && replace) readFile(target);
            Path stagedFront = Files.createTempFile(imported, id + "-", ".tmp");
            try {
                Files.writeString(stagedFront, preview.front().getName());
                installBlueprint(staging, target, stagedFront, direction, replace, editing, id, cost);
            } finally {
                Files.deleteIfExists(stagedFront);
            }
            return preview;
        } finally {
            Files.deleteIfExists(staging);
        }
    }

    private static void installBlueprint(Path staging, Path target, Path stagedFront, Path direction,
                                         boolean replace, boolean editing, String id, JsonObject cost) throws IOException {
        Path backup = null;
        Path previousFront = null;
        try {
            if (replace && Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
                backup = backup(target);
            }
            if (Files.exists(direction, LinkOption.NOFOLLOW_LINKS)) previousFront = backup(direction);
            if (replace) Files.move(staging, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            else Files.move(staging, target);
            try {
                Files.move(stagedFront, direction, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                if (editing) BlueprintClaimCosts.write(id, cost);
            } catch (IOException | RuntimeException failure) {
                restore(target, backup, failure);
                restore(direction, previousFront, failure);
                backup = previousFront = null;
                throw failure;
            }
        } finally {
            if (backup != null) Files.deleteIfExists(backup);
            if (previousFront != null) Files.deleteIfExists(previousFront);
        }
    }

    private static Path backup(Path file) throws IOException {
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Invalid template file " + file);
        Path copy = Files.createTempFile(file.getParent(), "blueprint-backup-", ".tmp");
        try {
            return Files.copy(file, copy, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException failure) {
            Files.deleteIfExists(copy);
            throw failure;
        }
    }

    private static void restore(Path file, Path backup, Exception failure) {
        try {
            if (backup == null) Files.deleteIfExists(file);
            else Files.move(backup, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException rollback) {
            failure.addSuppressed(rollback);
        }
    }

    public static Map<String, TrainSeries> previewPack(Path file) throws IOException {
        return StylePacks.read(file).series();
    }

    public static void installPack(Path file) throws IOException {
        String pack = StylePacks.read(file).languages().keySet().iterator().next();
        if (stylePackSources().containsKey(pack)) {
            throw new TemplateValidationException("duplicate_pack");
        }
        Path target = stylePackDirectory().resolve(pack + ".zip");
        Path stage = Files.createTempFile(stylePackDirectory(), "pack-", ".tmp");
        try {
            Files.copy(file, stage, StandardCopyOption.REPLACE_EXISTING);
            StylePacks.read(stage);
            Files.move(stage, target);
            reloadStylePacks();
        } finally {
            Files.deleteIfExists(stage);
        }
    }

    static synchronized void reloadStylePacks() {
        stylePacks = StylePacks.load(stylePackDirectory(), importedDirectory());
    }

    public static synchronized Preview previewEditableBlueprint(Path file, String id, @Nullable Direction front) throws IOException {
        CompoundTag root = readFile(file);
        Path direction = singleBlueprintDirectory().resolve(id + ".front");
        if (front == null && file.equals(singleBlueprintDirectory().resolve(id + EXTENSION))
            && Files.isRegularFile(direction, LinkOption.NOFOLLOW_LINKS)) {
            if (Files.size(direction) > 16) throw new TemplateValidationException("stored_front");
            front = Direction.byName(Files.readString(direction).trim());
            if (front == null || !front.getAxis().isHorizontal()) throw new TemplateValidationException("stored_front");
        }
        return BlueprintTemplate.read(id, root, front);
    }

    @Nullable
    public static TrainSeries selected() {
        var generation = Config.generation();
        Map<String, TrainSeries> available = new LinkedHashMap<>();
        for (String id : generation.groups().keySet()) {
            if (generation.groups().get(id) <= 0) continue;
            TrainSeries entry = selection(id);
            if (entry != null) available.put(id, entry);
        }
        String selected = generation.sample(available.keySet(), java.util.concurrent.ThreadLocalRandom.current());
        return selected == null ? null : available.get(selected);
    }

    @Nullable
    public static TrainSeries selection(String id) {
        if (DEFAULT_ID.equals(id)) return series(EXAMPLE_SERIES);
        if (id.contains(":")) return series(id);
        TrainTemplate template = validId(id) ? load(id) : null;
        return template == null ? null : new TrainSeries(id, Component.literal(template.name()),
            List.of(new TrainSeries.CarriageRange(template, 1, 1, false)), List.of(), null);
    }

    public static Component packLabel(String id) {
        if (id.isEmpty()) return Component.translatable("skyrail_on_call.config_screen.single_blueprints");
        String key = "skyrail_on_call.style_pack.pack." + id + ".name";
        String fallback = styleTranslation("en_us", key);
        return Component.translatableWithFallback(key, fallback == null ? id : fallback);
    }

    public static Component groupLabel(String id, Component fallback) {
        int split = id.indexOf(':');
        if (split < 0) return fallback;
        String key = "skyrail_on_call.style_pack.series." + id.replace(':', '.');
        String english = styleTranslation("en_us", key);
        return Component.translatableWithFallback(key, english == null ? id.substring(split + 1) : english);
    }

    public static Map<String, Component> choices() {
        Map<String, Component> choices = new LinkedHashMap<>();
        var ids = new TreeSet<String>();
        try (var paths = Files.newDirectoryStream(singleBlueprintDirectory(), "*" + EXTENSION)) {
            for (Path path : paths) {
                String file = path.getFileName().toString();
                String id = file.substring(0, file.length() - EXTENSION.length());
                if (validId(id)) {
                    ids.add(id);
                }
            }
        } catch (IOException error) {
            LOGGER.warn("Could not list train templates in {}", singleBlueprintDirectory(), error);
        }
        ids.remove(DEFAULT_ID);
        ids.forEach(id -> addChoice(choices, id));
        var series = stylePacks().series();
        for (String pack : List.of(CapturedTemplates.TEMPORARY_PACK + ":", "cloud_shuttle:", "cat_train:")) {
            series.forEach((id, entry) -> {
                if (id.startsWith(pack)) {
                    choices.put(id, entry.label());
                }
            });
        }
        series.forEach((id, entry) -> choices.putIfAbsent(id, entry.label()));
        return Collections.unmodifiableMap(choices);
    }

    private static void addChoice(Map<String, Component> choices, String id) {
        TrainTemplate template = load(id);
        if (template != null) {
            choices.put(id, DEFAULT_ID.equals(id) ? Component.translatable("skyrail_on_call.template.default")
                : Component.literal(template.name()));
        }
    }

    @Nullable
    private static TrainTemplate load(String id) {
        Path path = singleBlueprintDirectory().resolve(id + EXTENSION);
        try {
            return previewEditableBlueprint(path, id, null).template();
        } catch (IOException | RuntimeException error) {
            LOGGER.warn("Could not load train template {}: {}", path, error.getMessage());
            return null;
        }
    }

    static CompoundTag readFile(Path path) throws IOException {
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
            throw new TemplateValidationException("missing_file", path.getFileName().toString());
        }
        if (Files.size(path) > MAX_FILE_BYTES) {
            throw new TemplateValidationException("file_size");
        }
        try (var input = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
            return NbtIo.readCompressed(input, NbtAccounter.create(MAX_NBT_BYTES));
        }
    }

    private TrainTemplates() {}
}
