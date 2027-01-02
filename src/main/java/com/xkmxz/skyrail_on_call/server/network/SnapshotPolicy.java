package com.xkmxz.skyrail_on_call.server.network;

import com.xkmxz.skyrail_on_call.network.NetworkProtocol;
import com.xkmxz.skyrail_on_call.network.NetworkSession;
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

    public enum Menu { SKIP, ACK, FULL, LEGACY_DELTA, PATCH, ROUTE_PATCH }

    public static Menu navigation(NetworkSession session, int revision, CompoundTag previous, CompoundTag next) {
        if (revision < 0) return Menu.FULL;
        if (next.equals(previous)) return Menu.SKIP;
        if (previous.isEmpty() || revision == Integer.MAX_VALUE) return Menu.FULL;
        if (session.navigationPatch())
            return session.supports(NetworkProtocol.NAV_ROUTE_PATCH) ? Menu.ROUTE_PATCH : Menu.PATCH;
        return session.supports(NetworkProtocol.NAV_DELTA) ? Menu.LEGACY_DELTA : Menu.FULL;
    }

    public static Menu editor(NetworkSession session, boolean identical, boolean reply) {
        if (!identical) return Menu.FULL;
        if (!reply) return Menu.SKIP;
        return session.supports(NetworkProtocol.TRAIN_EDITOR_ACK) ? Menu.ACK : Menu.FULL;
    }

    public enum Catalog { FULL, UNCHANGED, WEIGHTS, APPLY }

    public static Catalog catalog(Conditional query, UUID layout, UUID revision) {
        if (!query.layout().equals(layout)) return Catalog.FULL;
        if (!revision.equals(query.revision())) return Catalog.WEIGHTS;
        return query.saving() ? Catalog.APPLY : Catalog.UNCHANGED;
    }

    public record History(long after, boolean resumed, boolean combined) {}

    public static History history(NetworkSession session, PerformanceHistory history, UUID world,
                                  long now, long after, @Nullable Resume resume) {
        boolean matched = resume != null && session.supports(NetworkProtocol.MONITOR_RESUMED)
            && world.equals(resume.world()) && resume.seconds() == history.seconds() && resume.mask() == history.mask()
            && after > 0 && after <= resume.now() && resume.now() <= now && history.containsSample(after);
        if (after < 0 || after > now || resume != null && !matched) after = 0;
        return new History(after, matched, session.supports(NetworkProtocol.MONITOR_COMBINED));
    }

    // 游标失效时仍用 Update 发送完整窗口，让客户端一次响应即可建立新基线。
    public record Traffic(@Nullable Frame previous, @Nullable Frame current, boolean extended) {}

    public static Traffic traffic(NetworkSession session, NetworkTraffic traffic, boolean allowed, @Nullable Long cursor) {
        if (allowed && cursor != null && session.supports(NetworkProtocol.TRAFFIC_UPDATE)) {
            Frame current = traffic.latest();
            if (current != null) {
                Frame previous = traffic.frame(cursor);
                if (previous != null && (current.second() < previous.second()
                    || current.second() - previous.second() >= NetworkTraffic.WINDOW)) previous = null;
                return new Traffic(previous, current, true);
            }
        }
        return new Traffic(null, null, session.supports(NetworkProtocol.TRAFFIC_BROADCAST_STATE));
    }
}
