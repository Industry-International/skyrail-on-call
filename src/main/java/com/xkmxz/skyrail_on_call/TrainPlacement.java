package com.xkmxz.skyrail_on_call;

import com.simibubi.create.AllBlocks;
import com.simibubi.create.content.trains.entity.Carriage;
import com.simibubi.create.content.trains.entity.CarriageBogey;
import com.simibubi.create.content.trains.entity.CarriageContraption;
import com.simibubi.create.content.trains.entity.TravellingPoint;
import com.simibubi.create.content.trains.bogey.AbstractBogeyBlock;
import com.simibubi.create.content.trains.graph.TrackGraph;
import com.simibubi.create.content.trains.graph.TrackGraphHelper;
import com.simibubi.create.content.trains.graph.TrackGraphLocation;
import com.simibubi.create.content.trains.track.ITrackBlock;
import java.util.List;
import net.createmod.catnip.data.Couple;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.apache.commons.lang3.tuple.Pair;

record TrainPlacement(TrackGraph graph, Direction forward, BlockPos anchor,
                      List<TravellingPoint> wheels) {
    private static final int BOGEY_SPACING = 3;
    private static final double EPSILON = 0.001;

    static TrainPlacement resolve(ServerLevel level, BlockPos trackPos) {
        if (!level.hasChunkAt(trackPos)) {
            return null;
        }
        BlockState state = level.getBlockState(trackPos);
        if (!(state.getBlock() instanceof ITrackBlock track)) {
            return null;
        }
        List<Vec3> axes = track.getTrackAxes(level, trackPos, state);
        if (axes.size() != 1) {
            return null;
        }
        Vec3 axis = axes.getFirst();
        if (axis.y != 0 || (axis.x == 0) == (axis.z == 0)) {
            return null;
        }

        TrackGraphLocation location = TrackGraphHelper.getGraphLocationAt(level, trackPos,
            Direction.AxisDirection.POSITIVE, axis);
        if (location == null) {
            return null;
        }
        TrackGraph graph = location.graph;
        var nodes = location.edge.map(graph::locateNode);
        var edge = graph.getConnection(nodes);
        if (edge == null || edge.isTurn() || edge.isInterDimensional()) {
            return null;
        }
        Direction forward = axis.x == 0 ? Direction.SOUTH : Direction.EAST;
        Vec3 step = Vec3.atLowerCornerOf(forward.getNormal());
        if (nodes.getSecond().getLocation().getLocation().subtract(nodes.getFirst().getLocation().getLocation())
            .dot(step) < 0) {
            nodes = Couple.create(nodes.getSecond(), nodes.getFirst());
            location.position = edge.getLength() - location.position;
            edge = graph.getConnection(nodes);
            if (edge == null) {
                return null;
            }
        }
        for (int offset = -BOGEY_SPACING - 1; offset <= 1; offset++) {
            BlockPos pos = trackPos.relative(forward, offset);
            if (!level.hasChunkAt(pos) || !track.trackEquals(state, level.getBlockState(pos))) {
                return null;
            }
        }

        double halfWheelSpacing = AllBlocks.SMALL_BOGEY.get().getWheelPointSpacing() / 2;
        // Create 的轮点坐标沿轨道法线偏移一格，即车厢锚点的高度。
        Vec3 center = Vec3.atBottomCenterOf(trackPos).add(0, 1 + track.getElevationAtCenter(level, trackPos, state), 0);
        List<TravellingPoint> wheels = new java.util.ArrayList<>(4);
        for (double offset : new double[] {halfWheelSpacing, -halfWheelSpacing,
            -BOGEY_SPACING + halfWheelSpacing, -BOGEY_SPACING - halfWheelSpacing}) {
            TravellingPoint point = new TravellingPoint(nodes.getFirst(), nodes.getSecond(), edge, location.position, false);
            double travelled = point.travel(graph, offset, point.steer(TravellingPoint.SteerDirection.NONE, new Vec3(0, 1, 0)));
            if (Math.abs(travelled - offset) > EPSILON || point.edge.isTurn() || point.edge.isInterDimensional()
                || point.getPosition(graph).distanceToSqr(center.add(step.scale(offset))) > EPSILON) {
                return null;
            }
            wheels.add(point);
        }
        return new TrainPlacement(graph, forward, trackPos.above(), wheels);
    }

    AABB space() {
        return new AABB(anchor.relative(forward, -BOGEY_SPACING)).minmax(new AABB(anchor))
            .expandTowards(0, 3, 0);
    }

    Carriage carriage() {
        var bogeyBlock = AllBlocks.SMALL_BOGEY.get();
        var front = new CarriageBogey(bogeyBlock, false, new CompoundTag(), wheels.get(0), wheels.get(1));
        var rear = new CarriageBogey(bogeyBlock, false, new CompoundTag(), wheels.get(2), wheels.get(3));
        return new Carriage(front, rear, BOGEY_SPACING);
    }

    CarriageContraption contraption(ServerLevel level) {
        return new Shuttle(level, forward);
    }

    private static final class Shuttle extends CarriageContraption {
        Shuttle(ServerLevel level, Direction forward) {
            // Create 的装配方向从首个转向架指向下一个转向架。
            super(forward.getOpposite());
            anchor = BlockPos.ZERO;
            bounds = new AABB(BlockPos.ZERO);
            BlockState bogey = AllBlocks.SMALL_BOGEY.getDefaultState().setValue(AbstractBogeyBlock.AXIS, forward.getAxis());
            add(level, BlockPos.ZERO, bogey);
            add(level, BlockPos.ZERO.relative(forward, -BOGEY_SPACING), bogey);
            for (int i = 0; i <= BOGEY_SPACING; i++) {
                add(level, BlockPos.ZERO.above().relative(forward, -i), Blocks.SPRUCE_PLANKS.defaultBlockState());
            }
            BlockPos frontControl = BlockPos.ZERO.above(2);
            BlockPos rearControl = frontControl.relative(forward, -BOGEY_SPACING);
            BlockState controls = AllBlocks.TRAIN_CONTROLS.getDefaultState();
            add(level, frontControl, controls.setValue(HorizontalDirectionalBlock.FACING, forward.getOpposite()));
            add(level, rearControl, controls.setValue(HorizontalDirectionalBlock.FACING, forward));
            BlockState seat = AllBlocks.SEATS.get(DyeColor.CYAN).getDefaultState();
            for (int i = 1; i < BOGEY_SPACING; i++) {
                BlockPos pos = frontControl.relative(forward, -i);
                add(level, pos, seat);
                getSeats().add(pos);
            }
            expandBoundsAroundAxis(Direction.Axis.Y);
        }

        private void add(ServerLevel level, BlockPos pos, BlockState state) {
            addBlock(level, pos, Pair.of(new StructureBlockInfo(pos, state, null), null));
        }
    }
}
