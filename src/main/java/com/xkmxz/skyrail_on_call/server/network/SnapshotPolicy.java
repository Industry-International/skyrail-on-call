package com.xkmxz.skyrail_on_call.server.network;

import com.xkmxz.skyrail_on_call.server.network.NetworkDiagnostics.Metric;
import com.xkmxz.skyrail_on_call.server.train.network.GenerationPayload.Conditional;
import com.xkmxz.skyrail_on_call.server.train.network.MonitorPayload.Resume;
import com.xkmxz.skyrail_on_call.server.train.runtime.NetworkTraffic;
import com.xkmxz.skyrail_on_call.server.train.runtime.NetworkTraffic.Frame;
import com.xkmxz.skyrail_on_call.server.train.runtime.PerformanceHistory;
import java.util.UUID;
import javax.annotation.Nullable;
import net.minecraft.nbt.CompoundTag;

/** 权限和请求校验由业务入口完成。这里选择同步方式，具体编码仍由各协议负责。 */
public final class SnapshotPolicy {
    private SnapshotPolicy() {}

    public enum Menu { SKIP, ACK, FULL, PATCH }

    public static Menu navigation(int revision, CompoundTag previous, CompoundTag next) {
        if (revision < 0) return Menu.FULL;
        if (next.equals(previous)) return Menu.SKIP;
        return previous.isEmpty() || revision == Integer.MAX_VALUE ? Menu.FULL : Menu.PATCH;
    }

    public static Menu editor(boolean identical, boolean reply) {
        if (!identical) return Menu.FULL;
        return reply ? Menu.ACK : Menu.SKIP;
    }

    public enum Catalog { FULL, UNCHANGED, WEIGHTS, APPLY }

    public static Menu config(boolean reading, UUID expected, UUID current) {
        if (reading) return Menu.FULL;
        return current.equals(expected) ? Menu.PATCH : Menu.SKIP;
    }

    public static Catalog catalog(Conditional query, UUID layout, UUID revision) {
        if (!query.layout().equals(layout)) return Catalog.FULL;
        if (!revision.equals(query.revision())) return Catalog.WEIGHTS;
        return query.saving() ? Catalog.APPLY : Catalog.UNCHANGED;
    }

    public record History(long after, boolean resumed) {}

    public static History history(NetworkDiagnostics diagnostics, PerformanceHistory history, UUID world,
                                  long now, long after, @Nullable Resume resume) {
        if (resume != null) {
            if (!world.equals(resume.world())) diagnostics.count(Metric.WORLD);
            else if (resume.seconds() != history.seconds() || resume.mask() != history.mask()) diagnostics.count(Metric.CONFIG);
            else if (after <= 0 || after > resume.now() || resume.now() > now || !history.containsSample(after))
                diagnostics.count(Metric.MISSING);
            else return new History(after, true);
            return new History(0, false);
        }
        if (after < 0 || after > now) {
            diagnostics.count(Metric.CURSOR);
            after = 0;
        }
        return new History(after, false);
    }

    public record Traffic(@Nullable Frame previous, @Nullable Frame current) {}

    public static Traffic traffic(NetworkTraffic traffic, boolean allowed, long cursor) {
        Frame current = allowed ? traffic.latest() : null;
        if (current == null || cursor == 0) return new Traffic(null, current);
        Frame previous = traffic.frame(cursor);
        if (previous == null || current.second() < previous.second()
            || current.second() - previous.second() >= NetworkTraffic.WINDOW) {
            traffic.diagnostics.count(Metric.CURSOR);
            previous = null;
        }
        return new Traffic(previous, current);
    }
}
