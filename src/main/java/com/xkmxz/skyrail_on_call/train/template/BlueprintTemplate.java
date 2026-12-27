package com.xkmxz.skyrail_on_call.train.template;

import com.simibubi.create.AllBlocks;
import com.simibubi.create.content.contraptions.actors.seat.SeatBlock;
import com.simibubi.create.content.trains.bogey.AbstractBogeyBlock;
import com.simibubi.create.content.trains.track.ITrackBlock;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;

final class BlueprintTemplate {
    private record Part(BlockPos pos, BlockState state) {}

    static TrainTemplates.Preview read(String name, CompoundTag root, Direction requestedFront) {
        if (!root.contains("size", Tag.TAG_LIST) || !root.contains("palette", Tag.TAG_LIST)
            || !root.contains("blocks", Tag.TAG_LIST) || root.contains("palettes")) {
            throw invalid("需要 Create 导出的单调色板结构蓝图");
        }
        BlockPos size = coordinates(root.getList("size", Tag.TAG_INT));
        if (size.getX() < 1 || size.getY() < 1 || size.getZ() < 1
            || size.getX() > 64 || size.getY() > 64 || size.getZ() > 64) {
            throw invalid("蓝图选区的每边须为 1 至 64 格");
        }
        ListTag palette = root.getList("palette", Tag.TAG_COMPOUND);
        ListTag entries = root.getList("blocks", Tag.TAG_COMPOUND);
        if (palette.isEmpty() || palette.size() > 4096 || entries.isEmpty() || entries.size() > 64 * 64 * 64) {
            throw invalid("蓝图的方块调色板或方块列表大小无效");
        }

        List<BlockState> states = new ArrayList<>(palette.size());
        for (Tag tag : palette) {
            states.add(blockState((CompoundTag) tag));
        }
        List<Part> parts = new ArrayList<>();
        List<BlockPos> bogeys = new ArrayList<>(2);
        var occupied = new HashSet<BlockPos>();
        for (Tag tag : entries) {
            CompoundTag entry = (CompoundTag) tag;
            BlockPos pos = coordinates(entry.getList("pos", Tag.TAG_INT));
            if (pos.getX() < 0 || pos.getY() < 0 || pos.getZ() < 0
                || pos.getX() >= size.getX() || pos.getY() >= size.getY() || pos.getZ() >= size.getZ()
                || !occupied.add(pos)) {
                throw invalid("蓝图方块坐标越界或重复 " + pos.toShortString());
            }
            int index = entry.getInt("state");
            if (!entry.contains("state", Tag.TAG_INT) || index < 0 || index >= states.size()) {
                throw invalid("蓝图方块状态编号无效 " + pos.toShortString());
            }
            BlockState state = states.get(index);
            if (state.isAir() || state.is(Blocks.STRUCTURE_VOID)) {
                continue;
            }
            if (state.getBlock() instanceof AbstractBogeyBlock bogey) {
                if (!AllBlocks.SMALL_BOGEY.has(state) || bogey.isUpsideDown(state)) {
                    throw invalid("仅支持正装的 Create 标准小转向架 " + pos.toShortString());
                }
                bogeys.add(pos);
            } else if (!(state.getBlock() instanceof ITrackBlock)
                && (!state.getFluidState().isEmpty() || state.hasBlockEntity() || entry.contains("nbt"))
                && !(AllBlocks.TRAIN_CONTROLS.has(state) && state.getFluidState().isEmpty())) {
                throw invalid("不支持的方块或方块数据 " + BuiltInRegistries.BLOCK.getKey(state.getBlock())
                    + " @ " + pos.toShortString());
            }
            parts.add(new Part(pos, state));
        }
        if (bogeys.size() != 2) {
            throw invalid("需要恰好两个小转向架，找到 " + bogeys.size() + " 个");
        }
        BlockPos first = bogeys.getFirst();
        BlockPos second = bogeys.getLast();
        BlockPos offset = second.subtract(first);
        if (offset.getY() != 0 || (offset.getX() == 0) == (offset.getZ() == 0)) {
            throw invalid("两个转向架须同高并沿东西或南北方向对齐");
        }
        Direction.Axis axis = offset.getX() == 0 ? Direction.Axis.Z : Direction.Axis.X;
        int spacing = Math.abs(offset.getX()) + Math.abs(offset.getZ());
        if (spacing < 3 || spacing > 16) {
            throw invalid("转向架间距须为 3 至 16 格，实际为 " + spacing);
        }
        if (parts.stream().anyMatch(part -> AllBlocks.SMALL_BOGEY.has(part.state())
            && part.state().getValue(AbstractBogeyBlock.AXIS) != axis)) {
            throw invalid("转向架的轨道轴向与排列方向不一致");
        }

        var fronts = EnumSet.noneOf(Direction.class);
        int seats = 0;
        for (Part part : parts) {
            if (AllBlocks.TRAIN_CONTROLS.has(part.state())) {
                Direction facing = part.state().getValue(HorizontalDirectionalBlock.FACING);
                if (facing.getAxis() != axis) {
                    throw invalid("驾驶台须与转向架纵轴对齐 " + part.pos().toShortString());
                }
                // Create 的前向驾驶台朝车尾，驾驶方向与方块 FACING 相反。
                fronts.add(facing.getOpposite());
            }
            if (part.state().getBlock() instanceof SeatBlock) {
                seats++;
            }
        }
        if (seats == 0 || fronts.isEmpty()) {
            throw invalid("车厢至少需要一个 Create 座椅和一个驾驶台");
        }
        Direction front = requestedFront;
        if (front == null) {
            if (fronts.size() != 1) {
                throw invalid("蓝图有双向驾驶台，请在文件名后指定 east、west、south 或 north");
            }
            front = fronts.iterator().next();
        } else if (!fronts.contains(front)) {
            throw invalid("指定的车头方向没有对应的驾驶台");
        }

        BlockPos anchor = first.relative(front, spacing).equals(second) ? second : first;
        Rotation rotation = switch (front) {
            case EAST -> Rotation.NONE;
            case WEST -> Rotation.CLOCKWISE_180;
            case SOUTH -> Rotation.COUNTERCLOCKWISE_90;
            case NORTH -> Rotation.CLOCKWISE_90;
            default -> throw invalid("车头须沿水平方向");
        };
        Map<BlockPos, BlockState> body = new LinkedHashMap<>();
        BlockPos min = BlockPos.ZERO.west(spacing);
        BlockPos max = BlockPos.ZERO;
        for (Part part : parts) {
            BlockPos pos = part.pos().subtract(anchor).rotate(rotation);
            BlockState state = part.state();
            if (AllBlocks.SMALL_BOGEY.has(state) || (state.getBlock() instanceof ITrackBlock && pos.getY() < 0)) {
                continue;
            }
            if (state.getBlock() instanceof ITrackBlock || pos.getX() < -spacing - 2 || pos.getX() > 2
                || pos.getY() < 0 || pos.getY() > 5 || Math.abs(pos.getZ()) > 2) {
                throw invalid("车身方块超出单节模板范围或包含车内铁轨 " + part.pos().toShortString());
            }
            body.put(pos, state.rotate(rotation));
            if (body.size() > 256) {
                throw invalid("车身最多支持 256 个方块");
            }
            min = new BlockPos(Math.min(min.getX(), pos.getX()), Math.min(min.getY(), pos.getY()), Math.min(min.getZ(), pos.getZ()));
            max = new BlockPos(Math.max(max.getX(), pos.getX()), Math.max(max.getY(), pos.getY()), Math.max(max.getZ(), pos.getZ()));
        }
        return new TrainTemplates.Preview(new TrainTemplate(name, spacing, Map.copyOf(body)), front, seats,
            max.subtract(min).offset(1, 1, 1));
    }

    private static BlockPos coordinates(ListTag list) {
        if (list.size() != 3 || !(list.getFirst() instanceof IntTag)) {
            throw invalid("结构坐标须包含三个整数");
        }
        return new BlockPos(list.getInt(0), list.getInt(1), list.getInt(2));
    }

    private static BlockState blockState(CompoundTag tag) {
        ResourceLocation id = ResourceLocation.tryParse(tag.getString("Name"));
        if (id == null || !BuiltInRegistries.BLOCK.containsKey(id)) {
            throw invalid("蓝图包含当前未安装的方块 " + tag.getString("Name"));
        }
        BlockState state = NbtUtils.readBlockState(BuiltInRegistries.BLOCK.asLookup(), tag);
        CompoundTag properties = tag.getCompound("Properties");
        CompoundTag resolved = NbtUtils.writeBlockState(state).getCompound("Properties");
        for (String property : properties.getAllKeys()) {
            if (!resolved.contains(property) || !properties.getString(property).equals(resolved.getString(property))) {
                throw invalid("蓝图方块属性无效 " + id + " / " + property);
            }
        }
        return state;
    }

    private static IllegalArgumentException invalid(String message) {
        return new IllegalArgumentException(message);
    }

    private BlueprintTemplate() {}
}
