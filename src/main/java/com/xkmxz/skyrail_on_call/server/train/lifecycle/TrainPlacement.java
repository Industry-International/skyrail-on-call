package com.xkmxz.skyrail_on_call.server.train.lifecycle;

import com.simibubi.create.AllBlocks;
import com.simibubi.create.content.trains.entity.Carriage;
import com.simibubi.create.content.trains.entity.CarriageBogey;
import com.simibubi.create.content.trains.entity.TravellingPoint;
import com.simibubi.create.content.trains.graph.TrackGraph;
import com.simibubi.create.content.trains.graph.TrackGraphHelper;
import com.simibubi.create.content.trains.graph.TrackGraphLocation;
import com.simibubi.create.content.trains.track.ITrackBlock;
import com.xkmxz.skyrail_on_call.train.template.TrainTemplate;
import java.util.ArrayList;
import java.util.List;
import net.createmod.catnip.data.Couple;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

public record TrainPlacement(TrackGraph graph, Direction forward,
                      List<Unit> units, List<Integer> carriageSpacing, int minTrackOffset, int maxTrackOffset) {
    private static final double EPSILON = 0.001;

    public record Unit(TrainTemplate template, BlockPos anchor, List<TravellingPoint> wheels) {
        Carriage carriage() {
            var bogeyBlock = AllBlocks.SMALL_BOGEY.get();
            var front = new CarriageBogey(bogeyBlock, false, new CompoundTag(), wheels.get(0), wheels.get(1));
            var rear = new CarriageBogey(bogeyBlock, false, new CompoundTag(), wheels.get(2), wheels.get(3));
            return new Carriage(front, rear, template.bogeySpacing());
        }
    }

    public List<TravellingPoint> wheels() {
        return units.getFirst().wheels();
    }

    public record TrackAnchor(TrackGraph graph, Direction forward, TravellingPoint point) {}

    public static TrackAnchor trackAnchor(ServerLevel level, BlockPos trackPos) {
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
        return new TrackAnchor(graph, forward,
            new TravellingPoint(nodes.getFirst(), nodes.getSecond(), edge, location.position, false));
    }

    record FormationLayout(List<Integer> offsets, List<Integer> spacing, int min, int max) {}

    static FormationLayout layout(List<TrainTemplate> formation) {
        var offsets = new ArrayList<Integer>();
        var spacing = new ArrayList<Integer>();
        int rear = 0;
        int min = Integer.MAX_VALUE;
        int max = Integer.MIN_VALUE;
        for (TrainTemplate template : formation) {
            int offset = 0;
            if (!offsets.isEmpty()) {
                TrainTemplate previous = formation.get(offsets.size() - 1);
                int gap = template.frontBodyOffset() - previous.rearBodyOffset() - previous.bogeySpacing() + 2;
                spacing.add(gap);
                offset = rear - gap;
            }
            offsets.add(offset);
            rear = offset - template.bogeySpacing();
            min = Math.min(min, offset + template.minTrackOffset());
            max = Math.max(max, offset + template.maxTrackOffset());
        }
        return new FormationLayout(offsets, spacing, min, max);
    }

    static TrainPlacement resolve(ServerLevel level, BlockPos trackPos, List<TrainTemplate> formation) {
        return resolve(level, trackPos, formation, null);
    }

    static TrainPlacement resolve(ServerLevel level, BlockPos trackPos, List<TrainTemplate> formation,
                                  Direction heading) {
        TrackAnchor anchor = trackAnchor(level, trackPos);
        if (anchor == null || (heading != null && heading.getAxis() != anchor.forward().getAxis())) {
            return null;
        }
        BlockState state = level.getBlockState(trackPos);
        ITrackBlock track = (ITrackBlock) state.getBlock();
        Direction forward = heading == null ? anchor.forward() : heading;
        Vec3 step = Vec3.atLowerCornerOf(forward.getNormal());
        TrackGraph graph = anchor.graph();
        TravellingPoint source = anchor.point();
        if (forward != anchor.forward()) {
            var nodes = Couple.create(source.node2, source.node1);
            var edge = graph.getConnection(nodes);
            if (edge == null) {
                return null;
            }
            source = new TravellingPoint(nodes.getFirst(), nodes.getSecond(), edge,
                source.edge.getLength() - source.position, false);
        }
        FormationLayout layout = layout(formation);
        for (int offset = layout.min(); offset <= layout.max(); offset++) {
            BlockPos pos = trackPos.relative(forward, offset);
            if (!level.hasChunkAt(pos) || !track.trackEquals(state, level.getBlockState(pos))) {
                return null;
            }
        }

        double halfWheelSpacing = AllBlocks.SMALL_BOGEY.get().getWheelPointSpacing() / 2;
        // Create 的轮点坐标沿轨道法线偏移一格，即车厢锚点的高度。
        Vec3 center = Vec3.atBottomCenterOf(trackPos).add(0, 1 + track.getElevationAtCenter(level, trackPos, state), 0);
        var units = new ArrayList<Unit>(formation.size());
        for (int index = 0; index < formation.size(); index++) {
            TrainTemplate template = formation.get(index);
            int offset = layout.offsets().get(index);
            var wheels = new ArrayList<TravellingPoint>(4);
            for (double wheelOffset : new double[] {halfWheelSpacing, -halfWheelSpacing,
                -template.bogeySpacing() + halfWheelSpacing, -template.bogeySpacing() - halfWheelSpacing}) {
                double displacement = offset + wheelOffset;
                var point = new TravellingPoint(source.node1, source.node2, source.edge, source.position, false);
                double travelled = point.travel(graph, displacement,
                    point.steer(TravellingPoint.SteerDirection.NONE, new Vec3(0, 1, 0)));
                if (Math.abs(travelled - displacement) > EPSILON || point.edge.isTurn() || point.edge.isInterDimensional()
                    || point.getPosition(graph).distanceToSqr(center.add(step.scale(displacement))) > EPSILON) {
                    return null;
                }
                wheels.add(point);
            }
            units.add(new Unit(template, trackPos.above().relative(forward, offset), List.copyOf(wheels)));
        }
        return new TrainPlacement(graph, forward, List.copyOf(units), List.copyOf(layout.spacing()),
            layout.min(), layout.max());
    }

    List<AABB> spaces() {
        var spaces = new ArrayList<AABB>();
        for (var unit : units) {
            spaces.add(unit.template().space(unit.anchor(), forward));
            for (BlockPos pos : unit.template().blocks().keySet()) {
                if (pos.getY() < 0) {
                    spaces.add(new AABB(unit.anchor().offset(TrainTemplate.orient(pos, forward))));
                }
            }
        }
        return spaces;
    }
}
