package com.xkmxz.skyrail_on_call.train.template;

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
import java.util.Map;
import java.util.TreeSet;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.neoforged.fml.loading.FMLPaths;
import org.slf4j.Logger;

public final class TrainTemplates {
    public static final String DEFAULT_ID = "default";
    public static final String CONFIG_KEY = "trainTemplate";
    private static final String EXTENSION = ".nbt";
    private static final String DEFAULT_RESOURCE = "/data/" + Skyrail_on_call.ID + "/train_templates/default.nbt";
    private static final String FRONT_TAG = "SkyrailFront";
    private static final long MAX_FILE_BYTES = 1024 * 1024;
    private static final long MAX_NBT_BYTES = 8 * MAX_FILE_BYTES;
    private static final Logger LOGGER = LogUtils.getLogger();

    public record Preview(TrainTemplate template, Direction front, int seats, BlockPos dimensions) {}

    private static Path directory() {
        return FMLPaths.CONFIGDIR.get().resolve(Skyrail_on_call.ID).resolve("train_templates");
    }

    private static Path importedDirectory() {
        return directory().resolve("imported");
    }

    public static void installDefault() {
        Path imported = importedDirectory();
        Path target = imported.resolve(DEFAULT_ID + EXTENSION);
        try {
            Files.createDirectories(imported);
            if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
                return;
            }
            try (var input = TrainTemplates.class.getResourceAsStream(DEFAULT_RESOURCE)) {
                if (input == null) {
                    throw new IOException("Missing bundled template " + DEFAULT_RESOURCE);
                }
                Path staging = Files.createTempFile(imported, DEFAULT_ID + "-", ".tmp");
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
            LOGGER.warn("Could not install default train template {}", target, error);
        }
    }

    public static boolean validId(Object value) {
        return value instanceof String id && id.matches("[a-z0-9][a-z0-9_-]{0,63}");
    }

    public static Preview importBlueprint(String file, Direction front) throws IOException {
        String id = file.endsWith(EXTENSION) ? file.substring(0, file.length() - EXTENSION.length()) : file;
        if (!validId(id) || DEFAULT_ID.equals(id)) {
            throw new TemplateValidationException("filename");
        }
        CompoundTag blueprint = readFile(directory().resolve(id + EXTENSION));
        Preview preview = BlueprintTemplate.read(id, blueprint, front);

        // 模板仅使用方块位置和状态，导入时丢弃实体和方块实体数据。
        blueprint.remove("entities");
        for (Tag entry : blueprint.getList("blocks", Tag.TAG_COMPOUND)) {
            ((CompoundTag) entry).remove("nbt");
        }
        blueprint.putString(FRONT_TAG, preview.front().getName());

        Path imported = importedDirectory();
        Files.createDirectories(imported);
        Path staging = Files.createTempFile(imported, id + "-", ".tmp");
        try {
            NbtIo.writeCompressed(blueprint, staging);
            if (Files.size(staging) > MAX_FILE_BYTES) {
                throw new TemplateValidationException("import_size");
            }
            Files.move(staging, imported.resolve(id + EXTENSION), StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(staging);
        }
        return preview;
    }

    @Nullable
    public static TrainTemplate selected() {
        String id = Config.trainTemplate();
        TrainTemplate template = load(id);
        return template == null && !DEFAULT_ID.equals(id) ? load(DEFAULT_ID) : template;
    }

    public static Map<String, Component> choices() {
        Map<String, Component> choices = new LinkedHashMap<>();
        var ids = new TreeSet<String>();
        try (var paths = Files.newDirectoryStream(importedDirectory(), "*" + EXTENSION)) {
            for (Path path : paths) {
                String file = path.getFileName().toString();
                String id = file.substring(0, file.length() - EXTENSION.length());
                if (validId(id)) {
                    ids.add(id);
                }
            }
        } catch (IOException error) {
            LOGGER.warn("Could not list train templates in {}", importedDirectory(), error);
        }
        if (ids.remove(DEFAULT_ID)) {
            addChoice(choices, DEFAULT_ID);
        }
        ids.forEach(id -> addChoice(choices, id));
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
        Path path = importedDirectory().resolve(id + EXTENSION);
        try {
            CompoundTag blueprint = readFile(path);
            Direction front = Direction.byName(blueprint.getString(FRONT_TAG));
            if (front == null || !front.getAxis().isHorizontal()) {
                throw new TemplateValidationException("stored_front");
            }
            return BlueprintTemplate.read(id, blueprint, front).template();
        } catch (IOException | RuntimeException error) {
            LOGGER.warn("Could not load train template {}: {}", path, error.getMessage());
            return null;
        }
    }

    private static CompoundTag readFile(Path path) throws IOException {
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
