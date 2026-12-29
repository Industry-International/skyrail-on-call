package com.xkmxz.skyrail_on_call.server.train.lifecycle;

import com.simibubi.create.Create;
import com.simibubi.create.api.contraption.BlockMovementChecks;
import com.simibubi.create.content.contraptions.AssemblyException;
import com.simibubi.create.content.contraptions.glue.SuperGlueEntity;
import com.simibubi.create.content.trains.bogey.AbstractBogeyBlock;
import com.simibubi.create.content.trains.entity.AddTrainPacket;
import com.simibubi.create.content.trains.entity.CarriageContraption;
import com.simibubi.create.content.trains.entity.CarriageContraptionEntity;
import com.simibubi.create.content.trains.entity.Train;
import com.simibubi.create.content.trains.graph.DimensionPalette;
import com.simibubi.create.content.trains.track.ITrackBlock;
import com.xkmxz.skyrail_on_call.block.entity.TrainEditorEntity;
import com.xkmxz.skyrail_on_call.mixin.create.OrientedContraptionAccess;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.createmod.catnip.platform.CatnipServices;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

public final class TrainEditing {
    private static final int LIFT = 3;
    private static final int RANGE = 8;
    private static final int MAX_EDIT_VOLUME = 64 * 64 * 64;

    public static void use(ServerLevel level, ServerPlayer player, TrainEditorEntity editor) {
        try {
            if (editor.active()) assemble(level, player, editor);
            else disassemble(level, player, editor);
        } catch (EditException failure) {
            player.sendSystemMessage(failure.message);
            if (failure.position != null) markBlocked(level, player, failure.position);
        }
    }

    public static UUID assignmentSession(ServerPlayer player, TrainEditorEntity editor) {
        var session = editor.session();
        if (session == null || !session.hasUUID("BlockOwnership")) {
            player.sendSystemMessage(message("assignment_unavailable"));
            return null;
        }
        if (!player.hasPermissions(2) && !player.getUUID().equals(session.getUUID("Editor"))) {
            player.sendSystemMessage(message("permission"));
            return null;
        }
        return session.getUUID("BlockOwnership");
    }

    public static boolean assignBlock(ServerLevel level, ServerPlayer player, TrainEditorEntity editor,
                                      BlockPos target, BlockPos reference) {
        var tags = editor.session().getList("Areas", Tag.TAG_COMPOUND);
        try {
            int carriage = -1;
            for (int i = 0; i < tags.size(); i++) {
                var tag = tags.getCompound(i);
                require(!ownsOriginal(tag, target), "assignment_original");
                if (reference != null && ownsOriginal(tag, reference)) carriage = i;
            }
            require(!target.equals(editor.getBlockPos()) && !level.getBlockState(target).isAir()
                && canCapture(level, target, level.getBlockState(target))
                && !(level.getBlockState(target).getBlock() instanceof AbstractBogeyBlock<?>),
                "invalid_block", target.toShortString());
            if (reference == null) {
                player.sendSystemMessage(message("assignment_reference", target.toShortString()));
                return true;
            }
            require(carriage >= 0 && !level.getBlockState(reference).isAir(), "assignment_carriage");
            var selected = Area.read(tags.getCompound(carriage));
            var box = selected.box;
            require(target.getX() >= box.minX() - 1 && target.getX() <= box.maxX() + 1
                && target.getY() >= box.minY() - 1 && target.getY() <= box.maxY() + 1
                && target.getZ() >= box.minZ() - 1 && target.getZ() <= box.maxZ() + 1, "assignment_range");
            checkPosition(level, target);
            for (int i = 0; i < tags.size(); i++) {
                var tag = tags.getCompound(i);
                var added = new HashSet<BlockPos>();
                for (long packed : tag.getLongArray("AddedBlocks")) added.add(BlockPos.of(packed));
                if (i == carriage ? added.add(target) : added.remove(target)) {
                    tag.putLongArray("AddedBlocks", added.stream().mapToLong(BlockPos::asLong).toArray());
                }
            }
            editor.setChanged();
            player.sendSystemMessage(message("assignment_done", target.toShortString(), carriage + 1));
            return true;
        } catch (EditException failure) {
            player.sendSystemMessage(failure.message);
            return false;
        }
    }

    private static boolean ownsOriginal(CompoundTag area, BlockPos pos) {
        return Arrays.stream(area.getLongArray("OriginalBlocks")).anyMatch(packed -> packed == pos.asLong());
    }

    private static void disassemble(ServerLevel level, ServerPlayer player, TrainEditorEntity editor) {
        Vec3 center = Vec3.atCenterOf(editor.getBlockPos());
        Train train = Create.RAILWAYS.trains.values().stream()
            .filter(candidate -> !candidate.invalid)
            .filter(candidate -> distance(level, candidate, center) <= RANGE * RANGE)
            .min(java.util.Comparator.comparingDouble(candidate -> distance(level, candidate, center)))
            .orElseThrow(() -> error("no_train"));
        require(TemporaryTrains.isSummoned(train), "no_train");
        checkPermission(player, TemporaryTrains.data(train).skyrail$claimant());
        require(train.graph != null && !train.derailed && Math.abs(train.speed) < 1e-5
            && Math.abs(train.targetSpeed) < 1e-5 && train.navigation.destination == null
            && TemporaryTrains.data(train).skyrail$journey() == null
            && !TemporaryTrains.hasPassengers(train) && train.canDisassemble(), "not_ready");

        List<Vec3> wheels = wheels(level, train);
        var areas = new ArrayList<Area>();
        var destinations = new HashSet<BlockPos>();
        for (var carriage : train.carriages) {
            var entity = carriage.anyAvailableEntity();
            require(entity != null && entity.level() == level
                && entity.getContraption() instanceof CarriageContraption, "not_ready");
            var body = (CarriageContraption) entity.getContraption();
            var transform = ((OrientedContraptionAccess) entity).skyrail$makeStructureTransform();
            transform.offset = transform.offset.above(LIFT);
            List<BlockPos> blocks = body.getBlocks().keySet().stream().map(transform::apply).toList();
            var box = BoundingBox.encapsulatingPositions(blocks).orElseThrow(() -> error("not_ready"));
            var bogeys = new CompoundTag();
            body.getBlocks().forEach((pos, info) -> {
                if (info.state().getBlock() instanceof AbstractBogeyBlock<?>) {
                    var target = transform.apply(pos);
                    bogeys.put(Long.toString(target.asLong()), NbtUtils.writeBlockState(transform.apply(info.state())));
                }
            });
            var area = new Area(box, transform.offset, transform.rotateFacing(body.getAssemblyDirection()), bogeys, blocks);
            require(bogeys.contains(Long.toString(area.anchor.asLong())), "bogeys");
            for (BlockPos pos : blocks) {
                checkPosition(level, pos);
                if (!destinations.add(pos)) throw blocked("overlap", pos);
                if (!level.getBlockState(pos).isAir() || !level.getFluidState(pos).isEmpty()
                    || !level.getEntities((Entity) null, new AABB(pos), e -> !e.isSpectator()
                        && !(e instanceof SuperGlueEntity)
                        && !(e instanceof CarriageContraptionEntity carriageEntity
                            && carriageEntity.getCarriage() != null
                            && carriageEntity.getCarriage().train == train)).isEmpty()) throw blocked("blocked", pos);
            }
            areas.add(area);
        }

        var session = new CompoundTag();
        var dimensions = new DimensionPalette();
        session.put("Train", train.write(dimensions, level.registryAccess()));
        dimensions.write(session);
        var savedAreas = new ListTag();
        areas.forEach(area -> savedAreas.add(area.save()));
        session.put("Areas", savedAreas);
        var savedWheels = new ListTag();
        wheels.forEach(point -> {
            var tag = new CompoundTag();
            tag.putDouble("X", point.x);
            tag.putDouble("Y", point.y);
            tag.putDouble("Z", point.z);
            savedWheels.add(tag);
        });
        session.put("Wheels", savedWheels);
        session.putUUID("Editor", player.getUUID());
        session.putUUID("BlockOwnership", UUID.randomUUID());
        editor.session(session);

        for (int i = 0; i < train.carriages.size(); i++) {
            var carriage = train.carriages.get(i);
            var entity = carriage.anyAvailableEntity();
            var body = (CarriageContraption) entity.getContraption();
            body.returnStorageForDisassembly(carriage.storage);
            entity.setPos(entity.position().add(0, LIFT, 0));
            entity.disassemble();
        }
        TemporaryTrains.remove(train);
        player.sendSystemMessage(message("lifted", train.name));
    }

    private static void assemble(ServerLevel level, ServerPlayer player, TrainEditorEntity editor) {
        CompoundTag session = editor.session();
        checkPermission(player, session.getUUID("Editor"));
        Train train;
        List<Vec3> wheels;
        try {
            train = Train.read(session.getCompound("Train"), level.registryAccess(),
                Create.RAILWAYS.trackNetworks, DimensionPalette.read(session));
            require(train.graph != null && !train.derailed && !Create.RAILWAYS.trains.containsKey(train.id), "track");
            wheels = wheels(level, train);
        } catch (RuntimeException failure) {
            throw error("track");
        }

        var savedWheels = session.getList("Wheels", Tag.TAG_COMPOUND);
        require(savedWheels.size() == wheels.size(), "track");
        for (int i = 0; i < wheels.size(); i++) {
            var point = savedWheels.getCompound(i);
            require(wheels.get(i).distanceToSqr(new Vec3(point.getDouble("X"), point.getDouble("Y"),
                point.getDouble("Z"))) < 1e-6, "track");
            if (i > 0) require(train.findCollidingTrain(level, wheels.get(i - 1), wheels.get(i),
                level.dimension()) == null, "occupied");
        }

        var areas = session.getList("Areas", Tag.TAG_COMPOUND);
        require(areas.size() == train.carriages.size(), "not_ready");
        var editAreas = areas.stream().map(tag -> Area.read((CompoundTag) tag)).toList();
        var captured = new HashSet<BlockPos>();
        var carriageBlocks = new ArrayList<List<BlockPos>>();
        var bodies = new ArrayList<CarriageContraption>();
        for (Area area : editAreas) {
            if (area.blocks == null) checkArea(level, area);
            var positions = new ArrayList<BlockPos>();
            for (BlockPos cursor : area.positions()) {
                BlockPos pos = cursor.immutable();
                checkPosition(level, pos);
                BlockState state = level.getBlockState(pos);
                String key = Long.toString(pos.asLong());
                if (area.bogeys.contains(key)) {
                    require(NbtUtils.writeBlockState(state).equals(area.bogeys.getCompound(key)), "bogeys");
                } else {
                    require(!(state.getBlock() instanceof AbstractBogeyBlock<?>), "bogeys");
                }
                if (state.isAir()) continue;
                require(canCapture(level, pos, state), "invalid_block", pos.toShortString());
                if (!captured.add(pos)) throw blocked("overlap", pos);
                if (occupied(level, new AABB(pos))) throw blocked("blocked", pos);
                positions.add(pos);
            }
            carriageBlocks.add(positions);
        }
        for (int i = 0; i < editAreas.size(); i++) {
            Area area = editAreas.get(i);
            var positions = carriageBlocks.get(i);
            for (BlockPos pos : positions) {
                var state = level.getBlockState(pos);
                for (AABB shape : state.getCollisionShape(level, pos).toAabbs()) {
                    AABB atTrack = shape.move(pos.getX(), pos.getY() - LIFT, pos.getZ());
                    BlockPos obstruction = obstructionAfterAssembly(level, atTrack, captured);
                    if (obstruction != null) throw blocked("blocked", obstruction);
                    if (occupied(level, atTrack)) throw blocked("blocked", pos.below(LIFT));
                }
            }
            try {
                bodies.add(TemplateContraptions.captureEdit(level, area.anchor, area.direction, positions));
            } catch (AssemblyException | IllegalStateException failure) {
                throw error("invalid_body");
            }
        }

        train.speed = 0;
        train.targetSpeed = 0;
        train.speedBeforeStall = null;
        train.currentStation = null;
        train.occupiedSignalBlocks.clear();
        train.reservedSignalBlocks.clear();
        train.occupiedObservers.clear();
        train.navigation.cancelNavigation();
        var data = TemporaryTrains.data(train);
        data.skyrail$journey(null);
        data.skyrail$emptySince(level.getServer().overworld().getGameTime());
        for (int i = 0; i < bodies.size(); i++) {
            var body = bodies.get(i);
            body.removeBlocksFromWorld(level, BlockPos.ZERO);
            train.carriages.get(i).setContraption(level, body);
        }
        train.collectInitiallyOccupiedSignalBlocks();
        Create.RAILWAYS.addTrain(train);
        Create.RAILWAYS.markTracksDirty();
        editor.session(null);
        CatnipServices.NETWORK.sendToAllClients(new AddTrainPacket(train));
        player.sendSystemMessage(message("assembled", train.name));
    }

    private static double distance(ServerLevel level, Train train, Vec3 center) {
        return train.carriages.stream().map(carriage -> carriage.anyAvailableEntity())
            .filter(entity -> entity != null && entity.level() == level)
            .mapToDouble(entity -> entity.getBoundingBox().distanceToSqr(center)).min().orElse(Double.POSITIVE_INFINITY);
    }

    private static BlockPos obstructionAfterAssembly(ServerLevel level, AABB target, Set<BlockPos> captured) {
        var targetShape = Shapes.create(target);
        for (BlockPos pos : BlockPos.betweenClosed(BlockPos.containing(target.minX, target.minY, target.minZ).offset(-1, -1, -1),
            BlockPos.containing(target.maxX, target.maxY, target.maxZ).offset(1, 1, 1))) {
            if (captured.contains(pos)) continue;
            if (!level.hasChunkAt(pos)) return pos.immutable();
            var shape = level.getBlockState(pos).getCollisionShape(level, pos).move(pos.getX(), pos.getY(), pos.getZ());
            if (Shapes.joinIsNotEmpty(shape, targetShape, BooleanOp.AND)) return pos.immutable();
        }
        return null;
    }

    private static boolean canCapture(ServerLevel level, BlockPos pos, BlockState state) {
        return !(state.getBlock() instanceof ITrackBlock)
            && BlockMovementChecks.isMovementAllowed(state, level, pos);
    }

    private static boolean occupied(ServerLevel level, AABB bounds) {
        return !level.getEntities((Entity) null, bounds, e -> !e.isSpectator()
            && !(e instanceof SuperGlueEntity)).isEmpty();
    }

    private static void checkPosition(ServerLevel level, BlockPos pos) {
        require(level.hasChunkAt(pos) && level.getWorldBorder().isWithinBounds(pos)
            && !level.isOutsideBuildHeight(pos) && !level.isOutsideBuildHeight(pos.below(LIFT)), "not_ready");
    }

    private static void markBlocked(ServerLevel level, ServerPlayer player, BlockPos pos) {
        for (var axis : Direction.Axis.values()) {
            for (int a = 0; a <= 1; a++) {
                for (int b = 0; b <= 1; b++) {
                    for (int step = 0; step <= 4; step++) {
                        double along = step / 4.0;
                        double x = axis.choose(along, a, a);
                        double y = axis.choose(a, along, b);
                        double z = axis.choose(b, b, along);
                        level.sendParticles(player, ParticleTypes.END_ROD, false,
                            pos.getX() + x, pos.getY() + y, pos.getZ() + z, 1, 0, 0, 0, 0);
                    }
                }
            }
        }
    }

    private static List<Vec3> wheels(ServerLevel level, Train train) {
        var points = new ArrayList<Vec3>();
        train.forEachTravellingPoint(point -> {
            require(point.edge != null && !point.edge.isTurn() && !point.edge.isInterDimensional()
                && point.node1.getLocation().dimension.equals(level.dimension()), "track");
            Vec3 pos = point.getPosition(train.graph);
            var track = BlockPos.containing(pos.subtract(0, 0.01, 0));
            require(level.hasChunkAt(track) && level.getBlockState(track).getBlock() instanceof ITrackBlock, "track");
            points.add(pos);
        });
        require(!points.isEmpty(), "track");
        return points;
    }

    private static void checkArea(ServerLevel level, Area area) {
        var box = area.box;
        require((long) box.getXSpan() * box.getYSpan() * box.getZSpan() <= MAX_EDIT_VOLUME
            && level.getWorldBorder().isWithinBounds(area.aabb())
            && !level.isOutsideBuildHeight(box.minY() - LIFT)
            && !level.isOutsideBuildHeight(box.maxY()), "not_ready");
        for (int x = box.minX() >> 4; x <= box.maxX() >> 4; x++) {
            for (int z = box.minZ() >> 4; z <= box.maxZ() >> 4; z++) {
                require(level.hasChunk(x, z), "not_ready");
            }
        }
    }

    private static void checkPermission(ServerPlayer player, java.util.UUID owner) {
        require(player.hasPermissions(2) || player.getUUID().equals(owner), "permission");
    }

    private static Component message(String key, Object... args) {
        return Component.translatable("skyrail_on_call.train_editor." + key, args);
    }

    private static EditException error(String key, Object... args) {
        return new EditException(message(key, args), null);
    }

    private static EditException blocked(String key, BlockPos pos) {
        return new EditException(message(key, pos.toShortString()), pos);
    }

    private static void require(boolean condition, String key, Object... args) {
        if (!condition) throw error(key, args);
    }

    private static final class EditException extends RuntimeException {
        final Component message;
        final BlockPos position;

        EditException(Component message, BlockPos position) {
            this.message = message;
            this.position = position;
        }
    }

    private record Area(BoundingBox box, BlockPos anchor, Direction direction, CompoundTag bogeys,
                        List<BlockPos> blocks) {
        Iterable<BlockPos> positions() {
            if (blocks != null) return blocks;
            return BlockPos.betweenClosed(box.minX(), box.minY(), box.minZ(), box.maxX(), box.maxY(), box.maxZ());
        }

        AABB aabb() {
            return new AABB(box.minX(), box.minY(), box.minZ(), box.maxX() + 1, box.maxY() + 1, box.maxZ() + 1);
        }

        CompoundTag save() {
            var tag = new CompoundTag();
            tag.putIntArray("Box", new int[]{box.minX(), box.minY(), box.minZ(), box.maxX(), box.maxY(), box.maxZ()});
            tag.putLong("Anchor", anchor.asLong());
            tag.putString("Direction", direction.getName());
            tag.put("Bogeys", bogeys);
            tag.putLongArray("OriginalBlocks", blocks.stream().mapToLong(BlockPos::asLong).toArray());
            return tag;
        }

        static Area read(CompoundTag tag) {
            int[] box = tag.getIntArray("Box");
            List<BlockPos> blocks = null;
            if (tag.contains("OriginalBlocks", Tag.TAG_LONG_ARRAY)) {
                blocks = new ArrayList<>();
                for (long packed : tag.getLongArray("OriginalBlocks")) blocks.add(BlockPos.of(packed));
                for (long packed : tag.getLongArray("AddedBlocks")) blocks.add(BlockPos.of(packed));
            }
            return new Area(new BoundingBox(box[0], box[1], box[2], box[3], box[4], box[5]),
                BlockPos.of(tag.getLong("Anchor")), Direction.byName(tag.getString("Direction")), tag.getCompound("Bogeys"),
                blocks);
        }
    }

    private TrainEditing() {}
}
