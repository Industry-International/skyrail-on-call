package com.xkmxz.skyrail_on_call.server.train.lifecycle;

import com.crystaelix.simurail.api.bogey.BogeySubtype;
import com.crystaelix.simurail.api.bogey.BogeyType;
import com.crystaelix.simurail.api.track.TrackTypeOverrides;
import com.crystaelix.simurail.content.bogey.PhysicsBogeyBlockEntity;
import com.crystaelix.simurail.content.bogey.PhysicsBogeyControlMode;
import com.simibubi.create.AllBlocks;
import com.simibubi.create.content.trains.track.ITrackBlock;
import com.simibubi.create.content.trains.track.TrackMaterial.TrackType;
import com.xkmxz.skyrail_on_call.server.train.journey.RailTraffic;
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
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

// Loaded only when Simurail and Sable are installed.
final class PhysicsTrainSpawner {
    private PhysicsTrainSpawner() {}

    static String spawn(ServerLevel level, List<BlockPos> tracks) {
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
            for (int i = -4; i <= 4; i++) {
                var pos = center.relative(forward, i);
                if (!level.hasChunkAt(pos) || !level.getBlockState(pos).equals(state)) break;
                path.add(Vec3.atBottomCenterOf(pos));
            }
            if (path.size() != 9) continue;
            var space = new AABB(center.above()).inflate(forward == Direction.EAST ? 3 : 1, 0,
                forward == Direction.SOUTH ? 3 : 1).expandTowards(0, 4, 0);
            if (!level.getWorldBorder().isWithinBounds(space) || space.maxY > level.getMaxBuildHeight()
                || BlockPos.betweenClosedStream(space.deflate(0.01)).anyMatch(pos ->
                    !level.hasChunkAt(pos) || !level.isEmptyBlock(pos))
                || !level.getEntities(null, space).isEmpty()
                || container.queryIntersecting(new BoundingBox3d(space)).iterator().hasNext()
                || !RailTraffic.canSpawn(level, path)) {
                failure = "obstructed";
                continue;
            }

            // Simurail measures the bogey centre from the rail surface.
            double height = center.getY() + track.getElevationAtCenter(level, center, state) + 1.625;
            var pose = new Pose3d();
            pose.position().set(center.getX() + 0.5, height, center.getZ() + 0.5);
            var vehicle = (ServerSubLevel) container.allocateNewSubLevel(pose);
            boolean complete = false;
            try {
                var plot = vehicle.getPlot();
                plot.newEmptyChunk(plot.getCenterChunk());
                var origin = plot.getCenterBlock();
                build(level, origin, forward, type);
                var mass = vehicle.getMassTracker().getCenterOfMass();
                if (mass == null) return "spawn_failed";
                var live = vehicle.logicalPose();
                live.rotationPoint().set(mass);
                live.position().set(center.getX() + mass.x() - origin.getX(),
                    height + mass.y() - origin.getY() - 0.5, center.getZ() + mass.z() - origin.getZ());
                container.physicsSystem().getPipeline().teleport(vehicle, live.position(), live.orientation());
                vehicle.updateLastPose();
                vehicle.updateBoundingBox();
                complete = true;
                return "command.physics_spawned";
            } finally {
                if (!complete && !vehicle.isRemoved()) container.removeSubLevel(vehicle, SubLevelRemovalReason.REMOVED);
            }
        }
        return failure;
    }

    private static void build(ServerLevel level, BlockPos origin, Direction forward, TrackType type) {
        var powered = origin.relative(forward, 2);
        var clutch = origin.relative(forward);
        for (int sign : new int[]{1, -1}) {
            var pos = origin.relative(forward, 2 * sign);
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
        for (int i = -3; i <= 3; i++) {
            var row = origin.above().relative(forward, i);
            for (int side = -1; side <= 1; side++) {
                var pos = row.relative(forward.getClockWise(), side);
                var block = pos.equals(powered.above()) ? Blocks.RED_CONCRETE
                    : pos.equals(clutch.above()) ? Blocks.LIME_CONCRETE : Blocks.SPRUCE_PLANKS;
                put(level, pos, block.defaultBlockState());
            }
        }
        var lever = Blocks.LEVER.defaultBlockState().setValue(BlockStateProperties.ATTACH_FACE, AttachFace.FLOOR)
            .setValue(BlockStateProperties.HORIZONTAL_FACING, forward).setValue(BlockStateProperties.POWERED, true);
        put(level, powered.above(2), lever);
        put(level, clutch.above(2), lever);
        put(level, origin.above(2), AllBlocks.SEATS.get(DyeColor.BLUE).getDefaultState());
        put(level, clutch, AllBlocks.CLUTCH.getDefaultState().setValue(BlockStateProperties.AXIS, forward.getAxis())
            .setValue(BlockStateProperties.POWERED, true));
        put(level, origin, AllBlocks.CREATIVE_MOTOR.getDefaultState().setValue(BlockStateProperties.FACING, forward));
    }

    private static void put(ServerLevel level, BlockPos pos, BlockState state) {
        if (!level.setBlock(pos, state, 3)) throw new IllegalStateException("Cannot place " + state + " at " + pos);
    }
}
