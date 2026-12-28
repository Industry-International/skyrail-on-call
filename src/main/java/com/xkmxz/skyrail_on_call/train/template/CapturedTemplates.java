package com.xkmxz.skyrail_on_call.train.template;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.simibubi.create.foundation.utility.CreatePaths;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;

public final class CapturedTemplates {
    public static final String TEMPORARY_PACK = "temporary";

    public record Part(CompoundTag blueprint, Direction front) {}

    public static final class TemporaryEdit {
        private final StylePackDraft draft;
        private Map<String, byte[]> original;

        private TemporaryEdit(StylePackDraft draft) {
            this.draft = draft;
            original = draft.entries();
        }

        public StylePackDraft draft() { return draft; }

        public void save() throws IOException {
            synchronized (CapturedTemplates.class) {
                synchronized (TrainTemplates.class) {
                    Path target = TrainTemplates.importedDirectory();
                    var current = StylePackDraft.openDirectory(target).entries();
                    if (!original.keySet().equals(current.keySet()) || original.entrySet().stream()
                        .anyMatch(entry -> !Arrays.equals(entry.getValue(), current.get(entry.getKey())))) {
                        throw new TemplateValidationException("temporary_changed");
                    }
                    draft.writeDirectory(target);
                    original = draft.entries();
                    TrainTemplates.reloadStylePacks();
                }
            }
        }
    }

    public static synchronized TemporaryEdit editTemporary() throws IOException {
        synchronized (TrainTemplates.class) {
            return new TemporaryEdit(temporaryDraft());
        }
    }

    public static Part capture(Collection<StructureBlockInfo> body, ListTag entities, Direction front,
                               boolean head, boolean stylePack) {
        if (body.size() > 64 * 64 * 64) throw new TemplateValidationException("palette");
        BlockPos min = new BlockPos(Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE);
        BlockPos max = new BlockPos(Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE);
        for (var block : body) {
            BlockPos pos = block.pos();
            min = new BlockPos(Math.min(min.getX(), pos.getX()), Math.min(min.getY(), pos.getY()), Math.min(min.getZ(), pos.getZ()));
            max = new BlockPos(Math.max(max.getX(), pos.getX()), Math.max(max.getY(), pos.getY()), Math.max(max.getZ(), pos.getZ()));
        }
        var root = new CompoundTag();
        var palette = new ListTag();
        var blocks = new ListTag();
        var states = new LinkedHashMap<BlockState, Integer>();
        for (var block : body) {
            int state = states.computeIfAbsent(block.state(), value -> {
                palette.add(NbtUtils.writeBlockState(value));
                return palette.size() - 1;
            });
            var entry = new CompoundTag();
            entry.put("pos", coordinates(block.pos().subtract(min)));
            entry.putInt("state", state);
            if (block.nbt() != null) entry.put("nbt", block.nbt().copy());
            blocks.add(entry);
        }
        root.put("size", coordinates(max.subtract(min).offset(1, 1, 1)));
        root.put("palette", palette);
        root.put("blocks", blocks);
        root.put("entities", entities);
        if (stylePack) BlueprintTemplate.read("capture", root, front, head, true);
        var structure = new StructureTemplate();
        structure.load(BuiltInRegistries.BLOCK.asLookup(), root);
        return new Part(structure.save(new CompoundTag()), front);
    }

    public static String schematicFilename(String input) {
        String name = input.strip();
        if (name.toLowerCase(Locale.ROOT).endsWith(".nbt")) name = name.substring(0, name.length() - 4);
        if (name.isBlank() || name.length() > 64 || name.endsWith(".") || name.endsWith(" ")
            || name.codePoints().anyMatch(character -> Character.isISOControl(character)
                || "<>:\"/\\|?*".indexOf(character) >= 0)
            || name.matches("(?i)(CON|PRN|AUX|NUL|COM[0-9¹²³]|LPT[0-9¹²³]) *(\\..*)?")) {
            return null;
        }
        return name + ".nbt";
    }

    public static void saveSchematic(String filename, Part part) throws IOException {
        if (!filename.equals(schematicFilename(filename))) throw new IllegalArgumentException("Invalid schematic filename");
        Path directory = CreatePaths.SCHEMATICS_DIR;
        Files.createDirectories(directory);
        Path stage = Files.createTempFile(directory, ".capture-", ".tmp");
        try {
            NbtIo.writeCompressed(part.blueprint(), stage);
            Files.move(stage, directory.resolve(filename));
        } finally {
            Files.deleteIfExists(stage);
        }
    }

    static synchronized void installTemporaryPack() throws IOException {
        Path directory = TrainTemplates.importedDirectory();
        StylePackDraft.recoverDirectory(directory);
        if (Files.isRegularFile(directory.resolve("pack.json"), LinkOption.NOFOLLOW_LINKS)) return;

        var draft = StylePackDraft.create(TEMPORARY_PACK);
        var example = new JsonObject();
        example.addProperty("id", TrainTemplates.DEFAULT_ID);
        var head = new JsonObject();
        head.addProperty("blueprint", TrainTemplates.DEFAULT_ID);
        head.addProperty("front", "east");
        example.add("head", head);
        draft.series().add(example);
        try (var input = CapturedTemplates.class.getResourceAsStream(
            "/data/skyrail_on_call/train_templates/cloud_shuttle.zip");
             var zip = new java.util.zip.ZipInputStream(java.util.Objects.requireNonNull(input))) {
            java.util.zip.ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (entry.getName().equals("blueprints/heads/shuttle_head.nbt")) {
                    draft.putBlueprint("heads", TrainTemplates.DEFAULT_ID, zip.readNBytes(StylePacks.MAX_ENTRY_BYTES + 1));
                    break;
                }
            }
        }
        draft.translation("zh_cn", "pack.temporary.name", "临时风格包");
        draft.translation("en_us", "pack.temporary.name", "Temporary Style Pack");
        draft.translation("zh_cn", "series.temporary.default", "示例列车");
        draft.translation("en_us", "series.temporary.default", "Example Train");
        if (Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) {
            try (var paths = Files.list(directory)) {
                if (paths.findAny().isPresent()) {
                    Files.move(directory, Files.createTempDirectory(directory.getParent(), "legacy-imported-")
                        .resolve("imported"), StandardCopyOption.ATOMIC_MOVE);
                }
            }
        }
        draft.writeDirectory(directory);
    }

    public static synchronized String save(String id, String name, List<Part> parts) throws IOException {
        return save(id, name, parts, "");
    }

    public static synchronized String save(String id, String name, List<Part> parts, String pack) throws IOException {
        if (!StylePackDraft.validId(id) || parts.size() < 2 || parts.size() > StylePackDraft.MAX_CARRIAGES) {
            throw new IllegalArgumentException("Invalid captured train series");
        }
        boolean temporary = pack.isEmpty();
        Path archive = temporary ? null : TrainTemplates.stylePackSources().get(pack);
        if (!temporary && (archive == null || !Files.isRegularFile(archive, LinkOption.NOFOLLOW_LINKS))) {
            throw new TemplateValidationException("missing_file", pack);
        }
        var draft = temporary ? temporaryDraft() : StylePackDraft.open(archive);
        if (!temporary && !pack.equals(draft.id())) throw new IOException("Style pack ID changed: " + archive);
        requireAvailable(draft, id);
        var series = new JsonObject();
        series.addProperty("id", id);
        var middle = new JsonArray();
        for (int index = 0; index < parts.size(); index++) {
            Part part = parts.get(index);
            String role = index == 0 ? "head" : index == parts.size() - 1 ? "tail" : "carriages";
            String folder = role.equals("carriages") ? role : role + "s";
            String suffix = "_part_" + (char) ('a' + index);
            String base = id.substring(0, Math.min(id.length(), 64 - suffix.length() - 1)) + suffix;
            String blueprintId = base;
            while (draft.hasBlueprint(folder, blueprintId)) {
                if (blueprintId.length() < 64) blueprintId += "_";
                else throw new IOException("No available blueprint ID for " + base);
            }
            var reference = new JsonObject();
            reference.addProperty("blueprint", blueprintId);
            reference.addProperty("front", part.front().getName());
            if (role.equals("carriages")) {
                reference.addProperty("min", 1);
                reference.addProperty("max", 1);
                middle.add(reference);
            } else {
                series.add(role, reference);
            }
            var bytes = new ByteArrayOutputStream();
            NbtIo.writeCompressed(part.blueprint(), bytes);
            draft.putBlueprint(folder, blueprintId, bytes.toByteArray());
        }
        series.add("carriages", middle);
        draft.series().add(series);
        for (String locale : List.of("en_us", "zh_cn")) {
            draft.translation(locale, seriesKey(draft, id), name);
        }
        if (temporary) {
            draft.writeDirectory(TrainTemplates.importedDirectory());
            TrainTemplates.reloadStylePacks();
        } else {
            draft.write(archive, true, true);
        }
        return draft.id() + ":" + id;
    }

    public static synchronized String transfer(String id, String pack, boolean append) throws IOException {
        if (!StylePackDraft.validId(id) || TrainTemplates.DEFAULT_ID.equals(id)
            || !StylePackDraft.validId(pack) || TEMPORARY_PACK.equals(pack)) {
            throw new TemplateValidationException("filename");
        }
        var source = temporaryDraft();
        var definition = source.series().asList().stream().map(element -> element.getAsJsonObject())
            .filter(series -> id.equals(series.get("id").getAsString()))
            .findFirst().orElseThrow(() -> new TemplateValidationException("missing_file", id));
        Path archive = TrainTemplates.stylePackSources().get(pack);
        StylePackDraft target;
        if (append) {
            if (archive == null || !Files.isRegularFile(archive, LinkOption.NOFOLLOW_LINKS)) {
                throw new TemplateValidationException("missing_file", pack);
            }
            target = StylePackDraft.open(archive);
            if (!pack.equals(target.id())) throw new IOException("Style pack ID changed: " + archive);
        } else {
            if (archive != null) throw new FileAlreadyExistsException(pack);
            target = StylePackDraft.create(pack);
            archive = target.installedTarget();
        }
        requireAvailable(target, id);
        var copy = definition.deepCopy();
        var copied = new LinkedHashMap<String, String>();
        copy.add("head", copyPart(source, target, "heads", copy.get("head"), copied));
        if (copy.has("carriages")) {
            var carriages = copy.getAsJsonArray("carriages");
            for (int index = 0; index < carriages.size(); index++) {
                carriages.set(index, copyPart(source, target, "carriages", carriages.get(index), copied));
            }
        }
        if (copy.has("tail")) {
            copy.add("tail", copyPart(source, target, "tails", copy.get("tail"), copied));
        }
        target.series().add(copy);
        for (String locale : List.of("en_us", "zh_cn")) {
            String name = source.translation(locale, seriesKey(source, id));
            target.translation(locale, seriesKey(target, id), name);
            if (!append) target.translation(locale, "pack." + pack + ".name", name);
            source.translation(locale, seriesKey(source, id), "");
        }
        target.write(archive, append, true);

        source.series().remove(definition);
        for (String path : copied.keySet()) {
            int split = path.indexOf('/');
            source.removeBlueprint(path.substring(0, split), path.substring(split + 1));
        }
        try {
            source.writeDirectory(TrainTemplates.importedDirectory());
        } catch (IOException failure) {
            throw new TemplateValidationException("transfer_cleanup", pack + ":" + id);
        }
        TrainTemplates.reloadStylePacks();
        return pack + ":" + id;
    }

    private static JsonElement copyPart(StylePackDraft source, StylePackDraft target, String folder,
                                        JsonElement part, LinkedHashMap<String, String> copied) throws IOException {
        String id = StylePackDraft.blueprint(part);
        String path = folder + "/" + id;
        String destination = copied.get(path);
        if (destination == null) {
            destination = id;
            int suffix = 1;
            while (target.hasBlueprint(folder, destination)) {
                int index = suffix++;
                String ending = "_" + (char) ('a' + index / 26) + (char) ('a' + index % 26);
                destination = id.substring(0, Math.min(id.length(), 64 - ending.length())) + ending;
            }
            target.putBlueprint(folder, destination, source.blueprintBytes(folder, id));
            copied.put(path, destination);
        }
        if (!part.isJsonObject()) return new JsonPrimitive(destination);
        part.getAsJsonObject().addProperty("blueprint", destination);
        return part;
    }

    private static StylePackDraft temporaryDraft() throws IOException {
        installTemporaryPack();
        var draft = StylePackDraft.openDirectory(TrainTemplates.importedDirectory());
        if (!TEMPORARY_PACK.equals(draft.id())) throw new IOException("Invalid temporary style pack ID");
        return draft;
    }

    private static void requireAvailable(StylePackDraft draft, String id) throws IOException {
        if (draft.series().asList().stream().anyMatch(entry -> id.equals(entry.getAsJsonObject().get("id").getAsString()))) {
            throw new FileAlreadyExistsException(draft.id() + ":" + id);
        }
    }

    private static String seriesKey(StylePackDraft draft, String id) {
        return "series." + draft.id() + "." + id;
    }

    private static ListTag coordinates(BlockPos pos) {
        var values = new ListTag();
        values.add(IntTag.valueOf(pos.getX()));
        values.add(IntTag.valueOf(pos.getY()));
        values.add(IntTag.valueOf(pos.getZ()));
        return values;
    }

    private CapturedTemplates() {}
}
