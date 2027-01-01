package com.xkmxz.skyrail_on_call.server.train.lifecycle;

import static com.xkmxz.skyrail_on_call.server.train.lifecycle.LoadedChunks.hasLoadedChunk;

import com.mojang.logging.LogUtils;
import com.simibubi.create.Create;
import com.simibubi.create.api.contraption.BlockMovementChecks;
import com.simibubi.create.content.contraptions.AssemblyException;
import com.simibubi.create.content.contraptions.glue.SuperGlueEntity;
import com.simibubi.create.content.trains.bogey.AbstractBogeyBlock;
import com.simibubi.create.content.trains.entity.AddTrainPacket;
import com.simibubi.create.content.trains.entity.Carriage;
import com.simibubi.create.content.trains.entity.CarriageContraption;
import com.simibubi.create.content.trains.entity.CarriageContraptionEntity;
import com.simibubi.create.content.trains.entity.Train;
import com.simibubi.create.content.trains.graph.DimensionPalette;
import com.simibubi.create.content.trains.track.ITrackBlock;
import com.xkmxz.skyrail_on_call.block.entity.TrainEditorEntity;
import com.xkmxz.skyrail_on_call.mixin.create.OrientedContraptionAccess;
import com.xkmxz.skyrail_on_call.server.train.motion.MotionResolver;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainRuntime;
import com.xkmxz.skyrail_on_call.server.train.signal.SignalControl;
import com.xkmxz.skyrail_on_call.train.state.JourneyState.Phase;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.createmod.catnip.platform.CatnipServices;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.Shapes;

public final class TrainEditing {
    private static final int LIFT = 3;
    private static final int RANGE = 8;
    private static final int MAX_EDIT_VOLUME = 64 * 64 * 64;
    private static final int MAX_EXPANSION_SELECTION = 4096;
    // 拆装在同一刻完成，保留票据供区块管理器在后续刻处理。
    private static final TicketType<UUID> EDIT_TICKET = TicketType.create("skyrail_train_edit", UUID::compareTo, 2);
    private static final int EDIT_TICKET_DISTANCE = 2;

    public static void trackEditor(ServerLevel level, TrainEditorEntity editor) {
        if (editor.active()) {
            TrainRuntime.lifecycle().activeEditors.computeIfAbsent(level, key -> new HashSet<>()).add(editor.getBlockPos());
        } else {
            untrackEditor(level, editor);
        }
    }

    public static void untrackEditor(ServerLevel level, TrainEditorEntity editor) {
        var editors = TrainRuntime.lifecycle().activeEditors.get(level);
        if (editors != null) editors.remove(editor.getBlockPos());
    }

    public record Result(Component message, boolean failed, BlockPos position, int carriage) {
        public Result(Component message, boolean failed, BlockPos position) {
            this(message, failed, position, 0);
        }
    }

    public record Candidate(UUID id, Component name, int carriages, BlockPos position, Component reason) {}

    @SuppressWarnings("resource")
    public static List<Candidate> candidates(ServerLevel level, ServerPlayer player, BlockPos station) {
        Vec3 center = Vec3.atCenterOf(station);
        return Create.RAILWAYS.trains.values().stream()
            .filter(train -> !train.invalid && TemporaryTrains.isSummoned(train))
            .flatMap(train -> train.carriages.stream().map(Carriage::anyAvailableEntity)
                .filter(entity -> entity != null && entity.level() == level)
                .min(java.util.Comparator.comparingDouble(entity -> entity.getBoundingBox().distanceToSqr(center)))
                .filter(entity -> entity.getBoundingBox().distanceToSqr(center) <= RANGE * RANGE)
                .map(entity -> new Candidate(train.id, train.name, train.carriages.size(), entity.blockPosition(),
                    unavailableReason(level, player, train))).stream())
            .sorted(java.util.Comparator.comparingDouble((Candidate train) -> train.position().distSqr(station))
                .thenComparing(Candidate::id))
            .toList();
    }

    private static Component unavailableReason(ServerLevel level, ServerPlayer player, Train train) {
        try {
            checkDisassembly(level, player, train);
            wheels(level, train);
            return null;
        } catch (EditException failure) {
            return failure.message;
        }
    }

    public static Result use(ServerLevel level, ServerPlayer player, TrainEditorEntity editor, UUID selected,
                             boolean reassembling) {
        String action = reassembling ? "reassembly_failed" : "disassembly_failed";
        try {
            require(editor.active() == reassembling, "gui.changed");
            if (reassembling) return new Result(assemble(level, player, editor), false, null);
            Train train = selected == null ? null : Create.RAILWAYS.trains.get(selected);
            require(train != null && !train.invalid && TemporaryTrains.isSummoned(train)
                && distance(level, train, Vec3.atCenterOf(editor.getBlockPos())) <= RANGE * RANGE, "gui.train_gone");
            return new Result(disassemble(level, player, editor, train), false, null);
        } catch (EditException failure) {
            return new Result(message(action, failure.message), true, failure.position, failure.carriage);
        } catch (RuntimeException failure) {
            LogUtils.getLogger().error("Train editing failed at {}", editor.getBlockPos(), failure);
            return new Result(message(action, message("unexpected", failure.getClass().getSimpleName())), true, null);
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

    public record ExpansionTarget(BlockPos station, UUID session, int carriage) {}

    public static ExpansionTarget findExpansionTarget(ServerLevel level, ServerPlayer player, BlockPos reference) {
        TrainEditorEntity match = null;
        int carriage = -1;
        if (!level.getBlockState(reference).isAir()) {
            for (var stationPos : TrainRuntime.lifecycle().activeEditors.getOrDefault(level, Set.of())) {
                if (!hasLoadedChunk(level, stationPos)
                    || !(level.getBlockEntity(stationPos) instanceof TrainEditorEntity editor)
                    || !editor.active() || !editor.session().hasUUID("BlockOwnership")) continue;
                var areas = editor.session().getList("Areas", Tag.TAG_COMPOUND);
                for (int i = 0; i < areas.size(); i++) {
                    if (!ownsOriginal(areas.getCompound(i), reference)) continue;
                    if (match != null) {
                        player.sendSystemMessage(message("expansion_ambiguous", reference.toShortString()));
                        return null;
                    }
                    match = editor;
                    carriage = i;
                }
            }
        }
        if (match == null) {
            player.sendSystemMessage(message("expansion_no_carriage"));
            return null;
        }
        UUID session = assignmentSession(player, match);
        return session == null ? null : new ExpansionTarget(match.getBlockPos(), session, carriage);
    }

    public static long[] previewExpansion(ServerLevel level, ServerPlayer player, TrainEditorEntity editor,
                                          BlockPos first, BlockPos second) {
        try {
            return expansionBlocks(level, editor, first, second);
        } catch (EditException failure) {
            player.sendSystemMessage(failure.message);
            if (failure.position != null) markBlocked(level, player, failure.position);
            return null;
        }
    }

    public static Result confirmExpansion(ServerLevel level, TrainEditorEntity editor, int carriage,
                                           BlockPos first, BlockPos second, long[] preview, long[] excluded) {
        try {
            var areas = editor.session().getList("Areas", Tag.TAG_COMPOUND);
            require(carriage >= 0 && carriage < areas.size(), "assignment_carriage");
            require(Arrays.equals(preview, expansionBlocks(level, editor, first, second)), "expansion_changed");
            var removed = positionSet(excluded);
            var added = positionSet(areas.getCompound(carriage).getLongArray("AddedBlocks"));
            int count = 0;
            for (long pos : preview) {
                if (removed.contains(pos)) continue;
                var block = BlockPos.of(pos);
                checkPosition(level, block);
                var state = level.getBlockState(block);
                if (!canCapture(level, block, state) || state.getBlock() instanceof AbstractBogeyBlock<?>) {
                    throw new EditException(message("invalid_block_type", blockId(state), block.toShortString()), block);
                }
                if (added.add(pos)) count++;
            }
            require(count > 0, "expansion_empty");
            areas.getCompound(carriage).putLongArray("AddedBlocks", added.stream().mapToLong(Long::longValue).toArray());
            editor.setChanged();
            return new Result(message("expansion_done", count, carriage + 1), false, null);
        } catch (EditException failure) {
            return new Result(failure.message, true, failure.position, carriage + 1);
        }
    }

    private static long[] expansionBlocks(ServerLevel level, TrainEditorEntity editor, BlockPos first, BlockPos second) {
        var bounds = BoundingBox.fromCorners(first, second);
        require((long) bounds.getXSpan() * bounds.getYSpan() * bounds.getZSpan() <= MAX_EXPANSION_SELECTION,
            "expansion_too_large", MAX_EXPANSION_SELECTION);
        var owned = new HashSet<Long>();
        var areas = editor.session().getList("Areas", Tag.TAG_COMPOUND);
        for (int i = 0; i < areas.size(); i++) {
            var area = areas.getCompound(i);
            for (long pos : area.getLongArray("OriginalBlocks")) owned.add(pos);
            for (long pos : area.getLongArray("AddedBlocks")) owned.add(pos);
        }
        var positions = new ArrayList<Long>();
        for (BlockPos pos : BlockPos.betweenClosed(first, second)) {
            if (pos.equals(editor.getBlockPos()) || owned.contains(pos.asLong())) continue;
            if (!hasLoadedChunk(level, pos)) throw blocked("chunk_unloaded", pos.immutable());
            var state = level.getBlockState(pos);
            if (state.isAir()) continue;
            positions.add(pos.asLong());
        }
        return positions.stream().mapToLong(Long::longValue).toArray();
    }

    private static Set<Long> positionSet(long[] positions) {
        var result = new HashSet<Long>();
        for (long pos : positions) result.add(pos);
        return result;
    }

    private static void checkDisassembly(ServerLevel level, ServerPlayer player, Train train) {
        var data = TemporaryTrains.data(train);
        checkPermission(player, data.skyrail$claimant());
        var journey = data.skyrail$journey();
        checkTrainTrack(train);
        require(Math.abs(train.speed) < 1e-5, "moving");
        require(Math.abs(train.targetSpeed) < 1e-5, "target_speed");
        require(train.navigation.destination == null, "navigating");
        if (journey != null && journey.phase() != Phase.WAITING) {
            throw error("journey", message("phase." + journey.phase().name().toLowerCase(java.util.Locale.ROOT)));
        }
        require(!TemporaryTrains.hasPassengers(train), "passengers");
        for (int i = 0; i < train.carriages.size(); i++) {
            var carriage = train.carriages.get(i);
            var entity = carriage.anyAvailableEntity();
            require(!carriage.presentInMultipleDimensions(), "carriage_cross_dimension", i + 1);
            require(entity != null, "carriage_unloaded", i + 1);
            //noinspection resource
            require(entity.level() == level, "carriage_wrong_dimension", i + 1);
            require(entity.getContraption() instanceof CarriageContraption, "carriage_structure", i + 1);
            require(net.minecraft.util.Mth.equal(entity.pitch, 0)
                && net.minecraft.util.Mth.equal((entity.yaw % 90 + 360) % 90, 0), "carriage_angle", i + 1);
        }
    }

    private static Component disassemble(ServerLevel level, ServerPlayer player, TrainEditorEntity editor, Train train) {
        checkDisassembly(level, player, train);

        List<Vec3> wheels = wheels(level, train);
        var areas = new ArrayList<Area>();
        var destinations = new HashSet<BlockPos>();
        for (int i = 0; i < train.carriages.size(); i++) {
            var carriage = train.carriages.get(i);
            var entity = carriage.anyAvailableEntity();
            var body = (CarriageContraption) entity.getContraption();
            var transform = ((OrientedContraptionAccess) entity).skyrail$makeStructureTransform();
            transform.offset = transform.offset.above(LIFT);
            List<BlockPos> blocks = body.getBlocks().keySet().stream().map(transform::apply).toList();
            require(!blocks.isEmpty(), "carriage_empty", i + 1);
            var box = BoundingBox.encapsulatingPositions(blocks).orElseThrow();
            var bogeys = new CompoundTag();
            body.getBlocks().forEach((pos, info) -> {
                if (info.state().getBlock() instanceof AbstractBogeyBlock<?>) {
                    var target = transform.apply(pos);
                    bogeys.put(Long.toString(target.asLong()), NbtUtils.writeBlockState(transform.apply(info.state())));
                }
            });
            var area = new Area(box, transform.offset, transform.rotateFacing(body.getAssemblyDirection()), bogeys, blocks);
            require(bogeys.contains(Long.toString(area.anchor.asLong())), "bogey_anchor", i + 1, area.anchor.toShortString());
            int carriageNumber = i + 1;
            for (var entry : body.getBlocks().entrySet()) {
                BlockPos pos = transform.apply(entry.getKey());
                checkPosition(level, pos);
                if (!destinations.add(pos)) throw blocked("overlap", pos);
                try {
                    var incoming = transform.apply(entry.getValue().state());
                    checkDisassemblyBlock(level, train, carriageNumber, pos, incoming);
                    if (!level.getFluidState(pos).isEmpty()) throw blocked("fluid_obstruction", pos);
                    if (occupied(level, new AABB(pos), train)) throw blocked("entity_obstruction", pos);
                } catch (EditException failure) {
                    throw carriageFailure(carriageNumber, failure);
                }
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

        withEditChunks(level, editor.getBlockPos(), wheels, destinations, () -> {
            editor.session(session);
            for (var carriage : train.carriages) {
                var entity = carriage.anyAvailableEntity();
                var body = (CarriageContraption) entity.getContraption();
                body.returnStorageForDisassembly(carriage.storage);
                entity.setPos(entity.position().add(0, LIFT, 0));
                entity.disassemble();
            }
            TemporaryTrains.remove(train);
        });
        return message("lifted", train.name);
    }

    private static void checkDisassemblyBlock(ServerLevel level, Train train, int carriage, BlockPos pos,
                                              BlockState incoming) {
        BlockState existing = level.getBlockState(pos);
        // Create places one block per cell and would replace an existing block even if the shapes are disjoint.
        if (existing.getBlock() instanceof ITrackBlock || existing.getDestroySpeed(level, pos) < 0
            || !existing.getCollisionShape(level, pos).isEmpty()) {
            throw disassemblyBlockObstruction(level, train, carriage, pos, pos);
        }
        for (AABB shape : incoming.getCollisionShape(level, pos).toAabbs()) {
            var obstruction = blockCollision(level, shape.move(pos.getX(), pos.getY(), pos.getZ()), Set.of(pos));
            if (obstruction != null) throw disassemblyBlockObstruction(level, train, carriage, pos, obstruction);
        }
    }

    private static EditException disassemblyBlockObstruction(ServerLevel level, Train train, int carriage,
                                                              BlockPos target, BlockPos obstruction) {
        LogUtils.getLogger().warn("Train disassembly blocked for {} ({}), carriage {}, in {}: block {} at ({}) obstructs placement at ({})",
            train.name.getString(), train.id, carriage, level.dimension().location(),
            blockId(level.getBlockState(obstruction)), obstruction.toShortString(), target.toShortString());
        return blockObstruction(level, obstruction);
    }

    private static Component assemble(ServerLevel level, ServerPlayer player, TrainEditorEntity editor) {
        CompoundTag session = editor.session();
        checkPermission(player, session.getUUID("Editor"));
        Train train;
        try {
            train = Train.read(session.getCompound("Train"), level.registryAccess(),
                Create.RAILWAYS.trackNetworks, DimensionPalette.read(session));
        } catch (RuntimeException failure) {
            LogUtils.getLogger().warn("Could not read saved train at {}", editor.getBlockPos(), failure);
            throw error("saved_train_invalid");
        }
        checkTrainTrack(train);
        require(!Create.RAILWAYS.trains.containsKey(train.id), "train_already_exists");
        List<Vec3> wheels = wheels(level, train);

        var savedWheels = session.getList("Wheels", Tag.TAG_COMPOUND);
        require(savedWheels.size() == wheels.size(), "wheel_count", savedWheels.size(), wheels.size());
        for (int i = 0; i < wheels.size(); i++) {
            var point = savedWheels.getCompound(i);
            require(wheels.get(i).distanceToSqr(new Vec3(point.getDouble("X"), point.getDouble("Y"),
                point.getDouble("Z"))) < 1e-6, "wheel_moved", i + 1, BlockPos.containing(wheels.get(i)).toShortString());
            if (i > 0) {
                var collision = train.findCollidingTrain(level, wheels.get(i - 1), wheels.get(i), level.dimension());
                if (collision != null) {
                    var pos = BlockPos.containing(collision.getSecond());
                    throw new EditException(message("train_obstruction", collision.getFirst().name, pos.toShortString()), pos);
                }
            }
        }

        var areas = session.getList("Areas", Tag.TAG_COMPOUND);
        require(areas.size() == train.carriages.size(), "carriage_count", areas.size(), train.carriages.size());
        var editAreas = areas.stream().map(tag -> Area.read((CompoundTag) tag)).toList();
        var captured = new HashMap<BlockPos, Integer>();
        var carriageBlocks = new ArrayList<List<BlockPos>>();
        for (int i = 0; i < editAreas.size(); i++) {
            Area area = editAreas.get(i);
            if (area.blocks == null) checkArea(level, area);
            var positions = new ArrayList<BlockPos>();
            for (BlockPos cursor : area.positions()) {
                BlockPos pos = cursor.immutable();
                checkPosition(level, pos);
                BlockState state = level.getBlockState(pos);
                String key = Long.toString(pos.asLong());
                if (area.bogeys.contains(key)) {
                    if (!NbtUtils.writeBlockState(state).equals(area.bogeys.getCompound(key))) {
                        throw blocked("bogey_changed", pos);
                    }
                } else {
                    if (state.getBlock() instanceof AbstractBogeyBlock<?>) throw blocked("bogey_added", pos);
                }
                if (state.isAir()) continue;
                require(canCapture(level, pos, state), "invalid_block_type", blockId(state), pos.toShortString());
                Integer previous = captured.putIfAbsent(pos, i + 1);
                if (previous != null) throw carriageCollision(i + 1, previous, pos.below(LIFT));
                if (occupied(level, new AABB(pos), null)) throw carriageFailure(i + 1, blocked("entity_obstruction", pos));
                positions.add(pos);
            }
            carriageBlocks.add(positions);
        }
        var shapesByCell = new HashMap<BlockPos, List<CarriageShape>>();
        for (int i = 0; i < carriageBlocks.size(); i++) {
            int carriage = i + 1;
            for (BlockPos pos : carriageBlocks.get(i)) {
                var state = level.getBlockState(pos);
                for (AABB shape : state.getCollisionShape(level, pos).toAabbs()) {
                    AABB atTrack = shape.move(pos.getX(), pos.getY() - LIFT, pos.getZ());
                    try {
                        BlockPos obstruction = blockCollision(level, atTrack, captured.keySet());
                        if (obstruction != null) throw blockObstruction(level, obstruction);
                        if (occupied(level, atTrack, null)) throw blocked("entity_obstruction", pos.below(LIFT));
                    } catch (EditException failure) {
                        throw carriageFailure(carriage, failure);
                    }
                    checkCarriageShape(shapesByCell, carriage, atTrack);
                }
            }
        }

        withEditChunks(level, editor.getBlockPos(), wheels, captured.keySet(), () -> {
            var bodies = new ArrayList<CarriageContraption>();
            for (int i = 0; i < editAreas.size(); i++) {
                Area area = editAreas.get(i);
                try {
                    bodies.add(TemplateContraptions.captureEdit(level, area.anchor, area.direction, carriageBlocks.get(i)));
                } catch (AssemblyException failure) {
                    throw new EditException(message("carriage_capture", i + 1, failure.component),
                        failure.hasPosition() ? failure.getPosition() : null, i + 1);
                } catch (IllegalStateException failure) {
                    throw error("carriage_capture", i + 1, failure.getMessage());
                }
            }

            MotionResolver.stop(train);
            train.currentStation = null;
            train.occupiedSignalBlocks.clear();
            SignalControl.release(train);
            train.reservedSignalBlocks.clear();
            train.occupiedObservers.clear();
            SignalControl.cancelNavigation(train);
            var data = TemporaryTrains.data(train);
            data.skyrail$journey(null);
            //noinspection resource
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
            TrainRuntime.broadcast("edit", train);
        });
        return message("assembled", train.name);
    }

    private static void withEditChunks(ServerLevel level, BlockPos editor, List<Vec3> wheels,
                                       Set<BlockPos> blocks, Runnable operation) {
        var chunks = new HashSet<ChunkPos>();
        chunks.add(new ChunkPos(editor));
        for (Vec3 wheel : wheels) chunks.add(new ChunkPos(BlockPos.containing(wheel)));
        for (BlockPos block : blocks) chunks.add(new ChunkPos(block));

        var source = level.getChunkSource();
        UUID ticketId = UUID.randomUUID();
        var acquired = new ArrayList<ChunkPos>(chunks.size());
        try {
            for (ChunkPos chunk : chunks) {
                source.addRegionTicket(EDIT_TICKET, chunk, EDIT_TICKET_DISTANCE, ticketId);
                acquired.add(chunk);
            }
            operation.run();
        } catch (RuntimeException | Error failure) {
            for (ChunkPos chunk : acquired) {
                source.removeRegionTicket(EDIT_TICKET, chunk, EDIT_TICKET_DISTANCE, ticketId);
            }
            throw failure;
        }
    }

    @SuppressWarnings("resource")
    private static double distance(ServerLevel level, Train train, Vec3 center) {
        return train.carriages.stream().map(Carriage::anyAvailableEntity)
            .filter(entity -> entity != null && entity.level() == level)
            .mapToDouble(entity -> entity.getBoundingBox().distanceToSqr(center)).min().orElse(Double.POSITIVE_INFINITY);
    }

    private static BlockPos blockCollision(ServerLevel level, AABB target, Set<BlockPos> ignored) {
        var targetShape = Shapes.create(target);
        for (BlockPos pos : BlockPos.betweenClosed(BlockPos.containing(target.minX, target.minY, target.minZ).offset(-1, -1, -1),
            BlockPos.containing(target.maxX, target.maxY, target.maxZ).offset(1, 1, 1))) {
            if (ignored.contains(pos)) continue;
            if (!hasLoadedChunk(level, pos)) throw blocked("chunk_unloaded", pos.immutable());
            var shape = level.getBlockState(pos).getCollisionShape(level, pos).move(pos.getX(), pos.getY(), pos.getZ());
            if (Shapes.joinIsNotEmpty(shape, targetShape, BooleanOp.AND)) return pos.immutable();
        }
        return null;
    }

    private static boolean canCapture(ServerLevel level, BlockPos pos, BlockState state) {
        return !(state.getBlock() instanceof ITrackBlock)
            && BlockMovementChecks.isMovementAllowed(state, level, pos);
    }

    private record CarriageShape(int carriage, AABB bounds) {}

    private static void checkCarriageShape(Map<BlockPos, List<CarriageShape>> shapesByCell, int carriage, AABB bounds) {
        var shape = new CarriageShape(carriage, bounds);
        for (BlockPos cursor : BlockPos.betweenClosed(BlockPos.containing(bounds.minX, bounds.minY, bounds.minZ),
            BlockPos.containing(Math.nextDown(bounds.maxX), Math.nextDown(bounds.maxY), Math.nextDown(bounds.maxZ)))) {
            var shapes = shapesByCell.computeIfAbsent(cursor.immutable(), ignored -> new ArrayList<>());
            for (var other : shapes) {
                if (other.carriage != carriage && bounds.intersects(other.bounds)) {
                    throw carriageCollision(carriage, other.carriage,
                        BlockPos.containing(bounds.intersect(other.bounds).getCenter()));
                }
            }
            shapes.add(shape);
        }
    }

    private static EditException carriageCollision(int first, int second, BlockPos pos) {
        return new EditException(message("carriage_collision", first, second, pos.toShortString()), pos, first);
    }

    private static EditException carriageFailure(int carriage, EditException failure) {
        return new EditException(message("carriage_obstruction", carriage, failure.message), failure.position, carriage);
    }

    private static boolean occupied(ServerLevel level, AABB bounds, Train ignoredTrain) {
        for (Entity entity : level.getEntities((Entity) null, bounds, e -> !e.isSpectator()
            && !(e instanceof SuperGlueEntity))) {
            if (!(entity instanceof CarriageContraptionEntity carriage)) return true;
            if (ignoredTrain != null && carriage.getCarriage() != null
                && carriage.getCarriage().train == ignoredTrain) continue;
            if (carriageIntersects(carriage, bounds)) return true;
        }
        return false;
    }

    private static boolean carriageIntersects(CarriageContraptionEntity entity, AABB bounds) {
        var contraption = entity.getContraption();
        if (contraption == null || contraption.getContraptionWorld() == null) return true;
        var localBounds = transformBounds(bounds, point -> entity.toLocalVector(point, 1, false));
        for (var info : contraption.getBlocks().values()) {
            var pos = info.pos();
            if (!new AABB(pos).inflate(1).intersects(localBounds)) continue;
            for (AABB shape : info.state().getCollisionShape(contraption.getContraptionWorld(), pos).toAabbs()) {
                var localShape = shape.move(pos.getX(), pos.getY(), pos.getZ());
                if (!localShape.intersects(localBounds)) continue;
                var worldShape = transformBounds(localShape, point -> entity.toGlobalVector(point, 1, false));
                if (worldShape.deflate(1e-7).intersects(bounds)) return true;
            }
        }
        return false;
    }

    private static AABB transformBounds(AABB bounds, java.util.function.UnaryOperator<Vec3> transform) {
        var first = transform.apply(new Vec3(bounds.minX, bounds.minY, bounds.minZ));
        var result = new AABB(first, first);
        for (int corner = 1; corner < 8; corner++) {
            var point = transform.apply(new Vec3((corner & 1) == 0 ? bounds.minX : bounds.maxX,
                (corner & 2) == 0 ? bounds.minY : bounds.maxY, (corner & 4) == 0 ? bounds.minZ : bounds.maxZ));
            result = result.minmax(new AABB(point, point));
        }
        return result;
    }

    private static void checkPosition(ServerLevel level, BlockPos pos) {
        if (!hasLoadedChunk(level, pos)) throw blocked("chunk_unloaded", pos);
        if (!level.getWorldBorder().isWithinBounds(pos)) throw blocked("world_border", pos);
        if (level.isOutsideBuildHeight(pos)) throw blocked("build_height", pos);
        if (level.isOutsideBuildHeight(pos.below(LIFT))) throw blocked("build_height", pos.below(LIFT));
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
            int wheel = points.size() + 1;
            require(point.edge != null, "wheel_disconnected", wheel);
            require(!point.edge.isInterDimensional()
                && point.node1.getLocation().dimension.equals(level.dimension()), "wheel_dimension", wheel);
            Vec3 pos = point.getPosition(train.graph);
            var track = BlockPos.containing(pos.subtract(0, 0.01, 0));
            require(!point.edge.isTurn(), "wheel_curve", wheel, track.toShortString());
            if (!hasLoadedChunk(level, track)) throw blocked("chunk_unloaded", track);
            if (!(level.getBlockState(track).getBlock() instanceof ITrackBlock)) throw blocked("track_missing", track);
            points.add(pos);
        });
        require(!points.isEmpty(), "no_wheels");
        return points;
    }

    private static void checkArea(ServerLevel level, Area area) {
        var box = area.box;
        require((long) box.getXSpan() * box.getYSpan() * box.getZSpan() <= MAX_EDIT_VOLUME,
            "edit_volume", area.anchor.toShortString());
        require(level.getWorldBorder().isWithinBounds(area.aabb()), "world_border", area.anchor.toShortString());
        require(!level.isOutsideBuildHeight(box.minY() - LIFT) && !level.isOutsideBuildHeight(box.maxY()),
            "build_height", area.anchor.toShortString());
        for (int x = box.minX() >> 4; x <= box.maxX() >> 4; x++) {
            for (int z = box.minZ() >> 4; z <= box.maxZ() >> 4; z++) {
                if (!level.hasChunk(x, z)) throw blocked("chunk_unloaded", new BlockPos(x << 4, box.minY(), z << 4));
            }
        }
    }

    private static void checkPermission(ServerPlayer player, java.util.UUID owner) {
        require(player.hasPermissions(2) || player.getUUID().equals(owner), "permission");
    }

    private static void checkTrainTrack(Train train) {
        require(!train.derailed, "derailed");
        require(train.graph != null, "track_graph_missing");
    }

    private static String blockId(BlockState state) {
        return BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
    }

    private static EditException blockObstruction(ServerLevel level, BlockPos pos) {
        return new EditException(message("block_obstruction", blockId(level.getBlockState(pos)), pos.toShortString()), pos);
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
        final int carriage;

        EditException(Component message, BlockPos position) {
            this(message, position, 0);
        }

        EditException(Component message, BlockPos position, int carriage) {
            this.message = message;
            this.position = position;
            this.carriage = carriage;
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
