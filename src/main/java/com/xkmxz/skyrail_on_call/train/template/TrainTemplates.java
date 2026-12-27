package com.xkmxz.skyrail_on_call.train.template;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.logging.LogUtils;
import com.simibubi.create.AllBlocks;
import com.simibubi.create.content.contraptions.actors.seat.SeatBlock;
import com.simibubi.create.content.trains.bogey.AbstractBogeyBlock;
import com.simibubi.create.content.trains.track.ITrackBlock;
import com.xkmxz.skyrail_on_call.Skyrail_on_call;
import com.xkmxz.skyrail_on_call.config.Config;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.fml.loading.FMLPaths;
import org.slf4j.Logger;

public final class TrainTemplates {
    public static final String DEFAULT_ID = "default";
    public static final String CONFIG_KEY = "trainTemplate";
    private static final String RESOURCE = "/data/skyrail_on_call/train_templates/default.json";
    private static final int MAX_BYTES = 64 * 1024;
    private static final Logger LOGGER = LogUtils.getLogger();

    private static Path directory() {
        return FMLPaths.CONFIGDIR.get().resolve(Skyrail_on_call.ID).resolve("train_templates");
    }

    public static void installDefault() {
        try {
            Files.createDirectories(directory());
            try (InputStream input = resource()) {
                Files.copy(input, directory().resolve(DEFAULT_ID + ".json"));
            }
        } catch (FileAlreadyExistsException ignored) {
            // 保留玩家已经安装的文件。
        } catch (IOException error) {
            LOGGER.warn("无法准备列车模板目录 {}", directory(), error);
        }
    }

    public static boolean validId(Object value) {
        return value instanceof String id && id.matches("[a-z0-9][a-z0-9_-]{0,63}");
    }

    public static TrainTemplate selected() {
        String id = Config.trainTemplate();
        TrainTemplate template = load(directory().resolve(id + ".json"));
        if (template != null) {
            return template;
        }
        return Builtin.TEMPLATE;
    }

    public static Map<String, String> choices() {
        Map<String, String> choices = new LinkedHashMap<>();
        choices.put(DEFAULT_ID, Builtin.TEMPLATE.name());
        try (var paths = Files.newDirectoryStream(directory(), "*.json")) {
            var sorted = new TreeSet<Path>();
            paths.forEach(sorted::add);
            for (Path path : sorted) {
                String file = path.getFileName().toString();
                String id = file.substring(0, file.length() - 5);
                if (!validId(id)) {
                    continue;
                }
                TrainTemplate template = load(path);
                if (template != null) {
                    choices.put(id, template.name());
                }
            }
        } catch (IOException error) {
            LOGGER.warn("无法列出列车模板目录 {}", directory(), error);
        }
        return Collections.unmodifiableMap(choices);
    }

    private static TrainTemplate load(Path path) {
        try {
            if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
                throw new IOException("模板必须是普通文件");
            }
            try (InputStream input = Files.newInputStream(path)) {
                return read(input);
            }
        } catch (IOException | RuntimeException | CommandSyntaxException error) {
            LOGGER.warn("无法加载列车模板 {}：{}", path, error.getMessage());
            return null;
        }
    }

    private static InputStream resource() {
        return Objects.requireNonNull(TrainTemplates.class.getResourceAsStream(RESOURCE), RESOURCE);
    }

    private static TrainTemplate read(InputStream input) throws IOException, CommandSyntaxException {
        byte[] bytes = input.readNBytes(MAX_BYTES + 1);
        if (bytes.length > MAX_BYTES) {
            throw new IllegalArgumentException("模板超过 64 KiB");
        }
        JsonObject root = JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8)).getAsJsonObject();
        if (integer(root.get("format"), 1, 1) != 1) {
            throw new IllegalArgumentException("不支持的模板格式");
        }
        String name = string(root.get("name")).strip();
        if (name.isEmpty() || name.length() > 64 || name.codePoints().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("名称须为 1 至 64 个字符且不含控制字符");
        }
        int spacing = integer(root.get("bogeySpacing"), 3, 16);
        var entries = root.getAsJsonArray("blocks");
        if (entries == null || entries.isEmpty() || entries.size() > 256) {
            throw new IllegalArgumentException("车身须含 1 至 256 个方块");
        }
        Map<BlockPos, BlockState> blocks = new LinkedHashMap<>();
        boolean seat = false;
        boolean controls = false;
        for (JsonElement entry : entries) {
            JsonObject block = entry.getAsJsonObject();
            var coordinate = block.getAsJsonArray("pos");
            if (coordinate == null || coordinate.size() != 3) {
                throw new IllegalArgumentException("pos 须含三个整数");
            }
            BlockPos pos = new BlockPos(integer(coordinate.get(0), -spacing - 2, 2),
                integer(coordinate.get(1), 0, 5), integer(coordinate.get(2), -2, 2));
            if (pos.equals(BlockPos.ZERO) || pos.equals(BlockPos.ZERO.west(spacing))) {
                throw new IllegalArgumentException("转向架位置已保留 " + pos);
            }
            BlockState state = BlockStateParser.parseForBlock(
                BuiltInRegistries.BLOCK.asLookup(), string(block.get("state")), false).blockState();
            boolean isControl = AllBlocks.TRAIN_CONTROLS.has(state);
            if (state.isAir() || !state.getFluidState().isEmpty() || state.getBlock() instanceof AbstractBogeyBlock
                || state.getBlock() instanceof ITrackBlock || (state.hasBlockEntity() && !isControl)) {
                throw new IllegalArgumentException("不支持的车身方块 " + state);
            }
            if (isControl && state.getValue(HorizontalDirectionalBlock.FACING).getAxis() != Direction.Axis.X) {
                throw new IllegalArgumentException("驾驶台须朝东或朝西 " + pos);
            }
            if (blocks.putIfAbsent(pos, state) != null) {
                throw new IllegalArgumentException("方块坐标重复 " + pos);
            }
            seat |= state.getBlock() instanceof SeatBlock;
            controls |= isControl;
        }
        if (!seat || !controls) {
            throw new IllegalArgumentException("车身至少需要一个 Create 座椅和一个驾驶台");
        }
        return new TrainTemplate(name, spacing, Collections.unmodifiableMap(blocks));
    }

    private static String string(JsonElement value) {
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
            throw new IllegalArgumentException("需要 JSON 字符串");
        }
        return value.getAsString();
    }

    private static int integer(JsonElement value, int min, int max) {
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) {
            throw new IllegalArgumentException("需要 JSON 整数");
        }
        int number = value.getAsBigDecimal().intValueExact();
        if (number < min || number > max) {
            throw new IllegalArgumentException("整数超出范围 " + min + " 至 " + max);
        }
        return number;
    }

    private static final class Builtin {
        private static final TrainTemplate TEMPLATE = loadBuiltin();

        private static TrainTemplate loadBuiltin() {
            try (InputStream input = resource()) {
                return read(input);
            } catch (IOException | CommandSyntaxException error) {
                throw new IllegalStateException("无法读取随模组提供的默认列车模板", error);
            }
        }
    }

    private TrainTemplates() {
    }
}
