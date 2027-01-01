package com.xkmxz.skyrail_on_call.server.train.lifecycle;

import static com.xkmxz.skyrail_on_call.server.train.lifecycle.LoadedChunks.hasLoadedChunk;

import com.crystaelix.simurail.api.bogey.BogeySubtype;
import com.crystaelix.simurail.api.bogey.BogeyType;
import com.crystaelix.simurail.api.track.TrackTypeOverrides;
import com.crystaelix.simurail.content.bogey.PhysicsBogeyBlockEntity;
import com.crystaelix.simurail.content.bogey.PhysicsBogeyControlMode;
import com.simibubi.create.content.trains.track.ITrackBlock;
import com.simibubi.create.content.trains.track.TrackMaterial.TrackType;
import com.xkmxz.skyrail_on_call.server.train.traffic.RailTraffic;
import com.xkmxz.skyrail_on_call.train.template.TrainTemplate;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.BoundingBox3d;
import dev.ryanhcode.sable.companion.math.Pose3d;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.storage.SubLevelRemovalReason;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;

// Loaded only when Simurail and Sable are installed.
final class PhysicsTrainSpawner {
    private PhysicsTrainSpawner() {}

    static String spawn(ServerLevel level, List<BlockPos> tracks, TrainTemplate template) {
        var container = SubLevelContainer.getContainer(level);
        if (container == null) return "spawn_failed";
        String failure = tracks.isEmpty() ? "command.no_track" : "command.physics_track";
        for (var center : tracks) {
            var state = level.getBlockState(center);
            if (!(state.getBlock() instanceof ITrackBlock track)) continue;
            var axes = track.getTrackAxes(level, center, state);
            if (axes.size() != 1) continue;
            var axis = axes.getFirst();
            if (axis.y != 0 || axis.x != 0 && axis.z != 0) continue;
            Direction forward = axis.x == 0 ? Direction.SOUTH : Direction.EAST;
            var type = TrackTypeOverrides.getTrackType(track.getMaterial());
            if (!BogeyType.hasDefault(type, false)) continue;
            var path = new ArrayList<Vec3>();
            var front = center.relative(forward, template.bogeySpacing() / 2);
            int min = template.minTrackOffset();
            int max = template.maxTrackOffset();
            for (int i = min; i <= max; i++) {
                var pos = front.relative(forward, i);
                if (!hasLoadedChunk(level, pos) || !level.getBlockState(pos).equals(state)) break;
                path.add(Vec3.atBottomCenterOf(pos));
            }
            if (path.size() != max - min + 1) continue;
            double height = center.getY() + track.getElevationAtCenter(level, center, state) + 1.625;
            var space = template.space(front.above(), forward).move(0, height - center.getY() - 1.5, 0);
            if (!level.getWorldBorder().isWithinBounds(space) || space.maxY > level.getMaxBuildHeight()
                || BlockPos.betweenClosedStream(space.deflate(0.01)).anyMatch(pos ->
                    !hasLoadedChunk(level, pos) || !level.isEmptyBlock(pos))
                || !level.getEntities(null, space).isEmpty()
                || container.queryIntersecting(new BoundingBox3d(space)).iterator().hasNext()
                || !RailTraffic.canSpawn(level, path)) {
                failure = "obstructed";
                continue;
            }

            // Simurail measures the bogey centre from the rail surface.
            var pose = new Pose3d();
            pose.position().set(center.getX() + 0.5, height, center.getZ() + 0.5);
            var vehicle = (ServerSubLevel) container.allocateNewSubLevel(pose);
            boolean complete = false;
            try {
                var plot = vehicle.getPlot();
                var origin = plot.getCenterBlock();
                var anchor = origin.relative(forward, template.bogeySpacing() / 2);
                var bounds = template.space(anchor, forward);
                var first = new ChunkPos(BlockPos.containing(bounds.minX, bounds.minY, bounds.minZ));
                var last = new ChunkPos(BlockPos.containing(bounds.maxX - 1, bounds.maxY - 1, bounds.maxZ - 1));
                ChunkPos.rangeClosed(first, last).forEach(plot::newEmptyChunk);
                build(level, anchor, forward, type, template);
                var mass = vehicle.getMassTracker().getCenterOfMass();
                if (mass == null) return "spawn_failed";
                var live = vehicle.logicalPose();
                live.rotationPoint().set(mass);
                live.position().set(center.getX() + mass.x() - origin.getX(),
                    height + mass.y() - origin.getY() - 0.5, center.getZ() + mass.z() - origin.getZ());
                container.physicsSystem().getPipeline().teleport(vehicle, live.position(), live.orientation());
                vehicle.updateLastPose();
                vehicle.updateBoundingBox();
                PhysicsTrainIdentity.markSpawned(vehicle);
                complete = true;
                return "command.physics_spawned";
            } finally {
                if (!complete && !vehicle.isRemoved()) container.removeSubLevel(vehicle, SubLevelRemovalReason.REMOVED);
            }
        }
        return failure;
    }

    private static void build(ServerLevel level, BlockPos anchor, Direction forward, TrackType type,
                              TrainTemplate template) {
        var schematic = TemplateContraptions.placeBlueprint(template, level, forward, anchor);
        for (int sign : new int[]{1, -1}) {
            var pos = sign > 0 ? anchor : anchor.relative(forward, -template.bogeySpacing());
            var id = sign > 0 ? "physics_bogey" : "unpowered_physics_bogey";
            var block = BuiltInRegistries.BLOCK.get(ResourceLocation.fromNamespaceAndPath("simurail", id));
            put(level, pos, block.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, forward));
            if (!(level.getBlockEntity(pos) instanceof PhysicsBogeyBlockEntity bogey)) {
                throw new IllegalStateException("Missing Simurail bogey at " + pos);
            }
            var options = bogey.getOptions();
            options.type = BogeySubtype.getDefault(type, false);
            options.controlMode = PhysicsBogeyControlMode.BRAKING;
            bogey.setChanged();
        }
        // Place the whole body before restoring block entities such as paired doors and seats.
        for (var offset : template.blocks()) {
            var pos = anchor.offset(TrainTemplate.orient(offset, forward));
            put(level, pos, schematic.getBlockState(pos));
        }
        for (var offset : template.blocks()) {
            var pos = anchor.offset(TrainTemplate.orient(offset, forward));
            var source = schematic.getBlockEntity(pos);
            // 结构中的普通方块可能没有方块实体。
            //noinspection ConstantValue
            if (source == null) continue;
            var target = level.getBlockEntity(pos);
            if (target == null || target.getType() != source.getType()) {
                throw new IllegalStateException("Missing block entity for " + template.name() + " at " + pos);
            }
            target.loadWithComponents(source.saveWithoutMetadata(level.registryAccess()), level.registryAccess());
            target.setChanged();
        }
    }

    private static void put(ServerLevel level, BlockPos pos, BlockState state) {
        if (state.isAir() || !level.setBlock(pos, state, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE)) {
            throw new IllegalStateException("Cannot place " + state + " at " + pos);
        }
    }
}
