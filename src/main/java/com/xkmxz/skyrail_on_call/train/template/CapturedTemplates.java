package com.xkmxz.skyrail_on_call.train.template;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.simibubi.create.foundation.utility.CreatePaths;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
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
    public record Part(CompoundTag blueprint, Direction front) {}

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

    public static String save(String id, String name, List<Part> parts, Path archive, String expectedPack) throws IOException {
        boolean append = archive != null;
        Path directory = TrainTemplates.importedDirectory().resolve(id);
        var draft = append ? StylePackDraft.open(archive) : StylePackDraft.create(id);
        String pack = draft.id();
        if (append && !pack.equals(expectedPack)) throw new IOException("Style pack ID changed: " + archive);
        if (!append && (Files.exists(directory, LinkOption.NOFOLLOW_LINKS)
            || Files.exists(draft.installedTarget(), LinkOption.NOFOLLOW_LINKS) || TrainTemplates.stylePackSources().containsKey(id))) {
            throw new TemplateValidationException("duplicate_pack");
        }
        if (draft.series().asList().stream().anyMatch(entry -> id.equals(entry.getAsJsonObject().get("id").getAsString()))) {
            throw new java.nio.file.FileAlreadyExistsException(pack + ":" + id);
        }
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
            if (!append) draft.translation(locale, "pack." + pack + ".name", name);
            draft.translation(locale, "series." + pack + "." + id, name);
        }
        if (append) draft.write(archive, true, true);
        else draft.writeDirectory(directory);
        return pack + ":" + id;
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
