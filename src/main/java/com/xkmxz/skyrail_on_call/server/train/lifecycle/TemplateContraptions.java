package com.xkmxz.skyrail_on_call.server.train.lifecycle;

import com.simibubi.create.content.contraptions.AssemblyException;
import com.simibubi.create.content.contraptions.StructureTransform;
import com.simibubi.create.content.contraptions.actors.seat.SeatBlock;
import com.simibubi.create.content.decoration.slidingDoor.SlidingDoorBlock;
import com.simibubi.create.content.schematics.SchematicProcessor;
import com.simibubi.create.content.trains.entity.CarriageContraption;
import com.xkmxz.skyrail_on_call.train.template.TrainTemplate;
import java.util.List;
import net.minecraft.nbt.CompoundTag;
import org.apache.commons.lang3.tuple.MutablePair;
import net.createmod.catnip.levelWrappers.SchematicLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.phys.AABB;

final class TemplateContraptions {
    static CarriageContraption create(TrainTemplate template, ServerLevel level, Direction forward) {
        BlockPos anchor = schematicAnchor(level);
        var schematic = placeBlueprint(template, level, forward, anchor);
        var carriage = new TemplateContraption(forward);
        try {
            if (!carriage.assemble(schematic, anchor) || carriage.getBlocks().size() != template.blocks().size() + 2) {
                throw new IllegalStateException("Incomplete carriage " + template.name());
            }
        } catch (AssemblyException failure) {
            throw new IllegalStateException("Could not assemble carriage " + template.name(), failure);
        }
        carriage.expandBoundsAroundAxis(Direction.Axis.Y);
        return carriage;
    }

    static List<AABB> collisionBoxes(TrainTemplate template, ServerLevel level) {
        BlockPos anchor = schematicAnchor(level);
        var schematic = placeBlueprint(template, level, Direction.EAST, anchor);
        var boxes = new java.util.ArrayList<AABB>();
        for (BlockPos offset : template.blocks()) {
            BlockPos pos = anchor.offset(offset);
            for (AABB shape : schematic.getBlockState(pos).getCollisionShape(schematic, pos).toAabbs()) {
                // The track point is horizontally centered on the bogey block and at its base.
                boxes.add(shape.move(offset.getX() - 0.5, offset.getY(), offset.getZ() - 0.5));
            }
        }
        return List.copyOf(boxes);
    }

    private static BlockPos schematicAnchor(ServerLevel level) {
        return new BlockPos(0, level.getMinBuildHeight() + 2, 0);
    }

    private static SchematicLevel placeBlueprint(TrainTemplate template, ServerLevel level, Direction forward,
                                                  BlockPos anchor) {
        var schematic = new SchematicLevel(BlockPos.ZERO, level);
        var rotation = template.rotation().getRotated(TrainTemplate.rotation(forward));
        var settings = new StructurePlaceSettings().setRotation(rotation).setIgnoreEntities(true)
            .setKnownShape(true).addProcessor(SchematicProcessor.INSTANCE);
        // 保留蓝图的连接形状，避免相邻方块尚未放置时触发拆除，并为车底预留高度。
        BlockPos origin = anchor.subtract(template.anchor().rotate(rotation));
        if (!template.structure().placeInWorld(schematic, origin, origin, settings, schematic.getRandom(), 2)) {
            throw new IllegalStateException("Could not place carriage " + template.name());
        }
        var transform = new StructureTransform(BlockPos.ZERO, Direction.Axis.Y, rotation, Mirror.NONE);
        schematic.getBlockEntities().forEach(transform::apply);

        return schematic;
    }

    // Create normally serializes actors after startMoving. Keep their ordered positions
    // separately so every new carriage still runs its own movement initialization.
    record Snapshot(CompoundTag data, List<BlockPos> actors) {
        Snapshot copy() {
            return new Snapshot(data.copy(), actors);
        }

        CarriageContraption restore(ServerLevel level) {
            var carriage = new CarriageContraption();
            carriage.readNBT(level, data, false);
            for (BlockPos pos : actors) {
                carriage.getActors().add(MutablePair.of(java.util.Objects.requireNonNull(carriage.getBlocks().get(pos)), null));
            }
            return carriage;
        }
    }

    static Snapshot snapshot(TrainTemplate template, ServerLevel level, Direction forward) {
        var carriage = create(template, level, forward);
        var actors = carriage.getActors().stream().map(actor -> actor.getLeft().pos()).toList();
        carriage.getActors().clear();
        carriage.getStorage().initialize();
        return new Snapshot(carriage.writeNBT(level.registryAccess(), false), actors);
    }

    static CarriageContraption captureEdit(ServerLevel level, BlockPos anchor, Direction direction,
                                           List<BlockPos> positions) throws AssemblyException {
        var carriage = new TemplateContraption(direction.getOpposite(), positions);
        if (!carriage.assemble(level, anchor) || carriage.getBlocks().size() != positions.size()) {
            throw new IllegalStateException("Incomplete edited carriage");
        }
        carriage.expandBoundsAroundAxis(Direction.Axis.Y);
        return carriage;
    }

    private TemplateContraptions() {}

    private static final class TemplateContraption extends CarriageContraption {
        private final List<BlockPos> editPositions;

        TemplateContraption(Direction forward) {
            this(forward, null);
        }

        TemplateContraption(Direction forward, List<BlockPos> editPositions) {
            super(forward.getOpposite());
            this.editPositions = editPositions;
        }

        // 蓝图已确定车厢范围，按完整选区采集，不依赖世界里的胶水连接。
        @Override
        public boolean searchMovedStructure(Level world, BlockPos pos, Direction forcedDirection) {
            anchor = pos;
            bounds = new AABB(BlockPos.ZERO);
            captureBlock(world, pos);
            var positions = editPositions == null ? ((SchematicLevel) world).getAllPositions() : editPositions;
            for (BlockPos block : positions) {
                if (!block.equals(pos)) captureBlock(world, block);
            }
            return true;
        }

        private void captureBlock(Level world, BlockPos pos) {
            var state = world.getBlockState(pos);
            // Create 滑门及其衍生车门仅在下半部创建方块实体。
            boolean upperSlidingDoor = state.getBlock() instanceof SlidingDoorBlock
                && state.getValue(SlidingDoorBlock.HALF) == DoubleBlockHalf.UPPER;
            if (state.isAir() || (state.hasBlockEntity() && !upperSlidingDoor && world.getBlockEntity(pos) == null)) {
                throw new IllegalStateException("Missing carriage block or block entity at " + pos + ": " + state);
            }
            addBlock(world, pos, capture(world, pos));
            if (state.getBlock() instanceof SeatBlock) getSeats().add(toLocalPos(pos));
        }
    }
}
