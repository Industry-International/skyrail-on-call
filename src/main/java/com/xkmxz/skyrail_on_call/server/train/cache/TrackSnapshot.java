package com.xkmxz.skyrail_on_call.server.train.cache;

import com.simibubi.create.content.trains.graph.TrackEdge;
import com.simibubi.create.content.trains.graph.TrackGraph;
import com.simibubi.create.content.trains.graph.TrackNodeLocation;
import java.util.List;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/** 有向边的稳定坐标和几何。节点网络 ID、图实例和信号状态都只在运行期有效。 */
public record TrackSnapshot(Node from, Node to, String material, double length, List<Vector> curve) {
    public record Node(int x, int y, int z, int offset) {
        public static Node of(TrackNodeLocation location) {
            return new Node(location.getX(), location.getY(), location.getZ(), location.yOffsetPixels);
        }

        public TrackNodeLocation location(ResourceKey<Level> dimension) {
            var result = new TrackNodeLocation(x / 2.0, y / 2.0, z / 2.0).in(dimension);
            result.yOffsetPixels = offset;
            return result;
        }
    }

    public record Vector(double x, double y, double z) {
        static Vector of(Vec3 point) {
            return new Vector(point.x, point.y, point.z);
        }
    }

    public static TrackSnapshot of(TrackEdge edge) {
        var turn = edge.getTurn();
        List<Vector> curve = turn == null ? List.of() : List.of(Vector.of(turn.starts.getFirst()),
            Vector.of(turn.starts.getSecond()), Vector.of(turn.axes.getFirst()), Vector.of(turn.axes.getSecond()),
            Vector.of(turn.normals.getFirst()), Vector.of(turn.normals.getSecond()));
        return new TrackSnapshot(Node.of(edge.node1.getLocation()), Node.of(edge.node2.getLocation()),
            edge.getTrackMaterial().id.toString(), edge.getLength(), curve);
    }

    public TrackEdge bind(TrackGraph graph, ResourceKey<Level> dimension) {
        var a = graph.locateNode(from.location(dimension));
        var b = graph.locateNode(to.location(dimension));
        if (a == null || b == null) return null;
        var edge = graph.getConnectionsFrom(a).get(b);
        return edge != null && !edge.isInterDimensional() && equals(of(edge)) ? edge : null;
    }
}
