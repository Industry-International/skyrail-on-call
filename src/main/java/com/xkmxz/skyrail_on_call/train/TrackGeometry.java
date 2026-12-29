package com.xkmxz.skyrail_on_call.train;

import com.simibubi.create.content.trains.graph.TrackEdge;
import com.simibubi.create.content.trains.graph.TrackGraph;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.world.phys.Vec3;

public record TrackGeometry(Vec3 start, Vec3 control1, Vec3 control2, Vec3 end) {
    private static final int VALUES_PER_EDGE = 12;

    public static TrackGeometry of(TrackGraph graph, TrackEdge edge, double from, double to) {
        // Use the same control points for both directions of a track.
        if (edge.node1.getNetId() > edge.node2.getNetId()) {
            var reverse = graph.getConnectionsFrom(edge.node2).get(edge.node1);
            if (reverse != null) {
                edge = reverse;
                from = 1 - from;
                to = 1 - to;
            }
        }
        var turn = edge.getTurn();
        if (turn == null) {
            var a = edge.getPosition(graph, 0).lerp(edge.getPosition(graph, 1), from);
            var b = edge.getPosition(graph, 0).lerp(edge.getPosition(graph, 1), to);
            return new TrackGeometry(a, a, b, b);
        }
        var a = turn.starts.getFirst();
        var b = turn.starts.getSecond();
        double handle = turn.getHandleLength();
        var curve = new TrackGeometry(a, a.add(turn.axes.getFirst().scale(handle)),
            b.add(turn.axes.getSecond().scale(handle)), b);
        if (from == 0 && to == 1) return curve;
        var first = curve.position(from);
        var last = curve.position(to);
        // A cubic restricted to [from, to] keeps its endpoint tangents, scaled to the new parameter range.
        return new TrackGeometry(first, first.add(curve.tangentThird(from).scale(to - from)),
            last.subtract(curve.tangentThird(to).scale(to - from)), last);
    }

    private Vec3 position(double t) {
        var middle = control1.lerp(control2, t);
        return start.lerp(control1, t).lerp(middle, t).lerp(middle.lerp(control2.lerp(end, t), t), t);
    }

    private Vec3 tangentThird(double t) {
        var middle = control2.subtract(control1);
        return control1.subtract(start).lerp(middle, t).lerp(middle.lerp(end.subtract(control2), t), t);
    }

    public void sample(double tolerance, Consumer<Vec3> point) {
        point.accept(start);
        subdivide(start, control1, control2, end, tolerance * tolerance, 0, point);
    }

    private static void subdivide(Vec3 a, Vec3 b, Vec3 c, Vec3 d, double toleranceSq, int depth, Consumer<Vec3> point) {
        if (depth >= 16 || (distanceToChordSq(a, d, b) <= toleranceSq && distanceToChordSq(a, d, c) <= toleranceSq)) {
            point.accept(d);
            return;
        }
        var ab = a.lerp(b, .5);
        var bc = b.lerp(c, .5);
        var cd = c.lerp(d, .5);
        var abc = ab.lerp(bc, .5);
        var bcd = bc.lerp(cd, .5);
        var middle = abc.lerp(bcd, .5);
        subdivide(a, ab, abc, middle, toleranceSq, depth + 1, point);
        subdivide(middle, bcd, cd, d, toleranceSq, depth + 1, point);
    }

    private static double distanceToChordSq(Vec3 a, Vec3 b, Vec3 point) {
        double x = b.x - a.x, z = b.z - a.z;
        double lengthSq = x * x + z * z;
        double fraction = lengthSq == 0 ? 0 : Math.clamp(((point.x - a.x) * x + (point.z - a.z) * z) / lengthSq, 0, 1);
        double dx = point.x - a.x - fraction * x, dz = point.z - a.z - fraction * z;
        return dx * dx + dz * dz;
    }

    public static long[] encode(List<TrackGeometry> curves) {
        var result = new long[curves.size() * VALUES_PER_EDGE];
        int index = 0;
        for (var curve : curves) {
            for (var point : List.of(curve.start, curve.control1, curve.control2, curve.end)) {
                result[index++] = Double.doubleToLongBits(point.x);
                result[index++] = Double.doubleToLongBits(point.y);
                result[index++] = Double.doubleToLongBits(point.z);
            }
        }
        return result;
    }

    public static List<TrackGeometry> decode(long[] values) {
        if (values.length % VALUES_PER_EDGE != 0) return List.of();
        var curves = new ArrayList<TrackGeometry>(values.length / VALUES_PER_EDGE);
        for (int i = 0; i < values.length; i += VALUES_PER_EDGE) {
            curves.add(new TrackGeometry(read(values, i), read(values, i + 3), read(values, i + 6), read(values, i + 9)));
        }
        return curves;
    }

    private static Vec3 read(long[] values, int index) {
        return new Vec3(Double.longBitsToDouble(values[index]), Double.longBitsToDouble(values[index + 1]),
            Double.longBitsToDouble(values[index + 2]));
    }
}

