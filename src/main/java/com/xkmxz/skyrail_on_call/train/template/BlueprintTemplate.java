package com.xkmxz.skyrail_on_call.train.template;

import com.mojang.logging.LogUtils;
import com.simibubi.create.AllBlocks;
import com.simibubi.create.content.contraptions.actors.seat.SeatBlock;
import com.simibubi.create.content.trains.bogey.AbstractBogeyBlock;
import com.simibubi.create.content.trains.track.ITrackBlock;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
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
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;

final class BlueprintTemplate {
    private record Part(BlockPos pos, BlockState state, CompoundTag entry) {}

    static final class MissingRequiredBlocks extends IllegalArgumentException {
        MissingRequiredBlocks(Set<ResourceLocation> missing) {
            super(invalid("missing_required_blocks", missing.toString()).getMessage());
        }
    }

    static TrainTemplates.Preview read(String name, CompoundTag root, Direction requestedFront) {
        return read(name, root, requestedFront, true, false);
    }

    static TrainTemplates.Preview read(String name, CompoundTag root, Direction requestedFront, boolean head, boolean stylePack) {
        if (!root.contains("size", Tag.TAG_LIST) || !root.contains("palette", Tag.TAG_LIST)
            || !root.contains("blocks", Tag.TAG_LIST) || root.contains("palettes")) {
            throw invalid("single_palette");
        }
        BlockPos size = coordinates(root.getList("size", Tag.TAG_INT));
        if (size.getX() < 1 || size.getY() < 1 || size.getZ() < 1
            || size.getX() > 64 || size.getY() > 64 || size.getZ() > 64) {
            throw invalid("size");
        }
        ListTag palette = root.getList("palette", Tag.TAG_COMPOUND);
        ListTag entries = root.getList("blocks", Tag.TAG_COMPOUND);
        if (palette.isEmpty() || palette.size() > 4096 || entries.isEmpty() || entries.size() > 64 * 64 * 64) {
            throw invalid("palette");
        }

        ListTag resolvedPalette = new ListTag();
        List<BlockState> states = new ArrayList<>(palette.size());
        List<ResourceLocation> blockIds = new ArrayList<>(palette.size());
        Set<ResourceLocation> missing = new LinkedHashSet<>();
        for (Tag tag : palette) {
            CompoundTag raw = (CompoundTag) tag;
            ResourceLocation id = ResourceLocation.tryParse(raw.getString("Name"));
            if (id == null) throw invalid("missing_block", raw.getString("Name"));
            if (id.equals(ResourceLocation.withDefaultNamespace("grass"))) {
                id = ResourceLocation.withDefaultNamespace("short_grass");
                raw = raw.copy();
                raw.putString("Name", id.toString());
            }
            blockIds.add(id);
            BlockState state = isPhysicsBogey(id) ? physicsBogey(raw)
                : BuiltInRegistries.BLOCK.containsKey(id) ? blockState(raw, id) : null;
            states.add(state);
            resolvedPalette.add(NbtUtils.writeBlockState(state == null ? Blocks.AIR.defaultBlockState() : state));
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
                throw invalid("position", pos.toShortString());
            }
            int index = entry.getInt("state");
            if (!entry.contains("state", Tag.TAG_INT) || index < 0 || index >= states.size()) {
                throw invalid("state_index", pos.toShortString());
            }
            BlockState state = states.get(index);
            if (state == null) {
                if (!stylePack) throw invalid("missing_block", blockIds.get(index).toString());
                missing.add(blockIds.get(index));
                continue;
            }
            if (state.isAir() || state.is(Blocks.STRUCTURE_VOID)) {
                continue;
            }
            if (state.getBlock() instanceof AbstractBogeyBlock<?> bogey) {
                if (!state.hasProperty(AbstractBogeyBlock.AXIS) || bogey.isUpsideDown(state)) {
                    throw invalid("bogey_type", pos.toShortString());
                }
                bogeys.add(pos);
            } else if (!(state.getBlock() instanceof ITrackBlock)
                && (state.liquid() || (entry.contains("nbt") && !entry.contains("nbt", Tag.TAG_COMPOUND)))) {
                throw invalid("unsupported_block", BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString(), pos.toShortString());
            }
            parts.add(new Part(pos, state, entry));
        }
        if (bogeys.size() < 2 && !missing.isEmpty()) throw new MissingRequiredBlocks(missing);
        if (bogeys.size() != 2) {
            throw invalid("bogey_count", bogeys.size());
        }
        BlockPos first = bogeys.getFirst();
        BlockPos second = bogeys.getLast();
        BlockPos offset = second.subtract(first);
        if (offset.getY() != 0 || (offset.getX() == 0) == (offset.getZ() == 0)) {
            throw invalid("bogey_alignment");
        }
        Direction.Axis axis = offset.getX() == 0 ? Direction.Axis.Z : Direction.Axis.X;
        int spacing = Math.abs(offset.getX()) + Math.abs(offset.getZ());
        int maxSpacing = stylePack ? 24 : 16;
        if (spacing < 3 || spacing > maxSpacing) {
            throw invalid("bogey_spacing", spacing, maxSpacing);
        }
        if (parts.stream().anyMatch(part -> part.state().getBlock() instanceof AbstractBogeyBlock<?>
            && part.state().getValue(AbstractBogeyBlock.AXIS) != axis)) {
            throw invalid("bogey_axis");
        }

        var fronts = EnumSet.noneOf(Direction.class);
        int seats = 0;
        for (Part part : parts) {
            if (AllBlocks.TRAIN_CONTROLS.has(part.state())) {
                Direction facing = part.state().getValue(HorizontalDirectionalBlock.FACING);
                if (facing.getAxis() != axis) {
                    throw invalid("controls_axis", part.pos().toShortString());
                }
                // Create 的前向驾驶台朝车尾，驾驶方向与方块 FACING 相反。
                fronts.add(facing.getOpposite());
            }
            if (part.state().getBlock() instanceof SeatBlock) {
                seats++;
            }
        }
        if (head && (seats == 0 || fronts.isEmpty())) {
            if (!missing.isEmpty()) throw new MissingRequiredBlocks(missing);
            throw invalid("required_parts");
        }
        Direction front = requestedFront;
        if (front == null) {
            if (fronts.size() > 1) {
                throw invalid("choose_front");
            }
            front = fronts.isEmpty() ? Direction.get(Direction.AxisDirection.POSITIVE, axis) : fronts.iterator().next();
        } else if (front.getAxis() != axis || (head && !fronts.contains(front))) {
            throw invalid("missing_controls");
        }

        if (!missing.isEmpty()) {
            LogUtils.getLogger().warn("Train blueprint {} has missing blocks; their positions are left empty: {}", name, missing);
        }

        BlockPos anchor = first.relative(front, spacing).equals(second) ? second : first;
        Rotation rotation = switch (front) {
            case EAST -> Rotation.NONE;
            case WEST -> Rotation.CLOCKWISE_180;
            case SOUTH -> Rotation.COUNTERCLOCKWISE_90;
            case NORTH -> Rotation.CLOCKWISE_90;
            default -> throw invalid("horizontal_front");
        };
        Set<BlockPos> body = new LinkedHashSet<>();
        ListTag carriageBlocks = new ListTag();
        int overhang = stylePack ? 8 : 2;
        int maxBlocks = stylePack ? 768 : 256;
        int minHeight = stylePack ? -1 : 0;
        BlockPos min = BlockPos.ZERO.west(spacing);
        BlockPos max = BlockPos.ZERO;
        var trucks = new java.util.HashMap<BlockPos, TrainTemplate.Bogey>();
        for (Part part : parts) {
            BlockPos pos = part.pos().subtract(anchor).rotate(rotation);
            BlockState state = part.state();
            if (pos.getY() < 0 && (state.getBlock() instanceof ITrackBlock
                || AllBlocks.TRACK_STATION.has(state) || state.is(Blocks.SHORT_GRASS))) {
                continue;
            }
            CompoundTag entry = part.entry();
            if (state.getBlock() instanceof AbstractBogeyBlock<?> bogey) {
                if (isPhysicsBogey(blockIds.get(entry.getInt("state")))) {
                    entry = entry.copy();
                    entry.remove("nbt");
                }
                trucks.put(pos, new TrainTemplate.Bogey(bogey, entry.getCompound("nbt").getCompound("BogeyData")));
            }
            carriageBlocks.add(entry);
            if (state.getBlock() instanceof AbstractBogeyBlock<?>) {
                continue;
            }
            if (state.getBlock() instanceof ITrackBlock || pos.getX() < -spacing - overhang || pos.getX() > overhang
                || pos.getY() < minHeight || pos.getY() > 5 || Math.abs(pos.getZ()) > 2) {
                throw invalid("body_bounds", part.pos().toShortString());
            }
            body.add(pos);
            if (body.size() > maxBlocks) {
                throw invalid("body_size", maxBlocks);
            }
            min = new BlockPos(Math.min(min.getX(), pos.getX()), Math.min(min.getY(), pos.getY()), Math.min(min.getZ(), pos.getZ()));
            max = new BlockPos(Math.max(max.getX(), pos.getX()), Math.max(max.getY(), pos.getY()), Math.max(max.getZ(), pos.getZ()));
        }
        // 仅在内存中提取车厢，保留原始坐标和方块实体，放置时统一旋转。
        CompoundTag carriage = new CompoundTag();
        carriage.put("size", root.get("size"));
        carriage.put("palette", resolvedPalette);
        carriage.put("blocks", carriageBlocks);
        StructureTemplate structure = new StructureTemplate();
        structure.load(BuiltInRegistries.BLOCK.asLookup(), carriage);
        var template = new TrainTemplate(name, spacing, Set.copyOf(body), structure, anchor, rotation,
            trucks.get(BlockPos.ZERO), trucks.get(BlockPos.ZERO.west(spacing)));
        return new TrainTemplates.Preview(template, front, seats,
            max.subtract(min).offset(1, 1, 1));
    }

    private static BlockPos coordinates(ListTag list) {
        if (list.size() != 3 || !(list.getFirst() instanceof IntTag)) {
            throw invalid("coordinates");
        }
        return new BlockPos(list.getInt(0), list.getInt(1), list.getInt(2));
    }

    private static boolean isPhysicsBogey(ResourceLocation id) {
        return id.getNamespace().equals("simurail") && id.getPath().equals("physics_bogey");
    }

    private static BlockState physicsBogey(CompoundTag tag) {
        CompoundTag properties = tag.getCompound("Properties");
        Direction facing = Direction.byName(properties.getString("facing"));
        if (facing == null || !facing.getAxis().isHorizontal() || "true".equals(properties.getString("inverted"))) {
            throw invalid("bogey_type", tag.getString("Name"));
        }
        return AllBlocks.SMALL_BOGEY.getDefaultState().setValue(AbstractBogeyBlock.AXIS, facing.getAxis());
    }

    private static BlockState blockState(CompoundTag tag, ResourceLocation id) {
        BlockState state = NbtUtils.readBlockState(BuiltInRegistries.BLOCK.asLookup(), tag);
        CompoundTag properties = tag.getCompound("Properties");
        CompoundTag resolved = NbtUtils.writeBlockState(state).getCompound("Properties");
        for (String property : properties.getAllKeys()) {
            if (!resolved.contains(property) || !properties.getString(property).equals(resolved.getString(property))) {
                throw invalid("block_property", id.toString(), property);
            }
        }
        return state;
    }

    private static TemplateValidationException invalid(String key, Object... args) {
        return new TemplateValidationException(key, args);
    }

    private BlueprintTemplate() {}
}
