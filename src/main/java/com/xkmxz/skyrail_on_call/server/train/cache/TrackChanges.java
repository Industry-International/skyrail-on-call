package com.xkmxz.skyrail_on_call.server.train.cache;

import com.simibubi.create.content.trains.graph.TrackEdge;
import com.simibubi.create.content.trains.graph.TrackGraph;
import com.simibubi.create.content.trains.graph.TrackNodeLocation;
import java.util.HashSet;
import java.util.Set;

/** 每张图记录最近的连接变化。缓存读取只检查上次使用以来的变更。 */
public final class TrackChanges {
    public interface Owner {
        TrackChanges skyrail$changes();
    }

    private final TrackNodeLocation[] history = new TrackNodeLocation[512];
    private long sequence;

    public void changed(TrackNodeLocation node) {
        history[(int) (sequence++ % history.length)] = node;
    }

    public void reset() {
        sequence += history.length + 1;
    }

    public static final class Dependencies {
        private final TrackChanges changes;
        private final Set<TrackNodeLocation> nodes = new HashSet<>();
        private long checked;

        public Dependencies(TrackGraph graph) {
            changes = ((Owner) graph).skyrail$changes();
            checked = changes.sequence;
        }

        public void include(TrackEdge edge) {
            nodes.add(edge.node1.getLocation());
            nodes.add(edge.node2.getLocation());
        }

        public void include(Dependencies previous) {
            nodes.addAll(previous.nodes);
        }

        public boolean valid() {
            if (changes.sequence - checked > changes.history.length) return false;
            while (checked < changes.sequence) {
                if (nodes.contains(changes.history[(int) (checked % changes.history.length)])) return false;
                checked++;
            }
            return true;
        }
    }
}
