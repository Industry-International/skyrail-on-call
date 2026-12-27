package com.xkmxz.skyrail_on_call.train.template;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;

public final class CapturedTemplates {
    public record Part(CompoundTag blueprint, Direction front) {}

    public static Part capture(Collection<StructureBlockInfo> body, Direction front, boolean head, boolean multi) {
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
            blocks.add(entry);
        }
        root.put("size", coordinates(max.subtract(min).offset(1, 1, 1)));
        root.put("palette", palette);
        root.put("blocks", blocks);
        BlueprintTemplate.read("capture", root, front, head, multi);
        root.putString("SkyrailFront", front.getName());
        return new Part(root, front);
    }

    public static void save(String id, String name, List<Part> parts) throws IOException {
        if (parts.size() == 1) {
            Files.createDirectories(TrainTemplates.importedDirectory());
            var stage = Files.createTempFile(TrainTemplates.importedDirectory(), "capture-", ".tmp");
            try {
                Part part = parts.getFirst();
                NbtIo.writeCompressed(part.blueprint(), stage);
                TrainTemplates.importNewBlueprint(stage, id, part.front());
            } finally {
                Files.deleteIfExists(stage);
            }
            return;
        }

        var draft = StylePackDraft.create(id);
        if (Files.exists(draft.installedTarget()) || TrainTemplates.seriesIds().stream().anyMatch(key -> key.startsWith(id + ":"))) {
            throw new TemplateValidationException("duplicate_pack");
        }
        var series = new JsonObject();
        series.addProperty("id", id);
        var middle = new JsonArray();
        for (int index = 0; index < parts.size(); index++) {
            Part part = parts.get(index);
            String role = index == 0 ? "head" : index == parts.size() - 1 ? "tail" : "carriages";
            String blueprintId = "part_" + (char) ('a' + index);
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
            draft.putBlueprint(role + (role.equals("carriages") ? "" : "s"), blueprintId, bytes.toByteArray());
        }
        series.add("carriages", middle);
        draft.series().add(series);
        for (String locale : List.of("en_us", "zh_cn")) {
            draft.translation(locale, "pack." + id + ".name", name);
            draft.translation(locale, "series." + id + "." + id, name);
        }
        draft.write(TrainTemplates.stylePackDirectory().resolve(id + ".zip"), false, true);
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
