package com.xkmxz.skyrail_on_call.server.callsign;

import com.simibubi.create.Create;
import com.simibubi.create.content.trains.entity.Train;
import com.simibubi.create.content.trains.signal.SignalBlock.SignalType;
import com.simibubi.create.content.trains.signal.SignalBlockEntity;
import com.simibubi.create.content.trains.signal.SignalBoundary;
import com.simibubi.create.content.trains.signal.SignalEdgeGroup;
import com.simibubi.create.content.trains.station.GlobalStation;
import com.simibubi.create.content.trains.station.StationBlockEntity;
import com.xkmxz.skyrail_on_call.block.entity.CallSignEntity;
import com.xkmxz.skyrail_on_call.server.train.journey.NavigationTrips;
import com.xkmxz.skyrail_on_call.server.train.journey.StationStops;
import com.xkmxz.skyrail_on_call.server.train.lifecycle.TemporaryTrains;
import com.xkmxz.skyrail_on_call.train.state.JourneyState.Phase;
import com.xkmxz.skyrail_on_call.server.train.journey.SignalControl;
import java.util.Locale;
import java.util.function.Predicate;
import javax.annotation.Nullable;
import net.minecraft.core.GlobalPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BlockEntity;

public final class RailDisplayData {
    private RailDisplayData() {}

    private static Component text(String key) {
        return Component.translatable("skyrail_on_call.display." + key);
    }

    public static Component stopName(ServerLevel level, BlockEntity source) {
        var bindings = StationBindings.get(level);
        var link = bindings.at(source.getBlockPos());
        if (link != null) {
            var name = CallStopNames.lookup(level, bindings.nameKey(link.sign(), link.track()));
            if (name != null) return name.component(level.registryAccess());
        } else if (source instanceof CallSignEntity sign) {
            var name = sign.track() == null ? sign.localName() : CallStopNames.lookup(level, sign.track());
            if (name != null) return name.component(level.registryAccess());
        }
        var station = station(source, bindings, link);
        return station == null ? text("unnamed") : Component.literal(station.name);
    }

    @Nullable
    private static GlobalStation station(BlockEntity source, StationBindings bindings, StationBindings.Link link) {
        if (source instanceof StationBlockEntity platform) return platform.getStation();
        if (link == null) return null;
        var graph = bindings.graph(link);
        return graph == null ? null : link.station(graph);
    }

    private record Service(@Nullable Train train, String status) {}

    private static Service service(ServerLevel level, BlockEntity source) {
        var bindings = StationBindings.get(level);
        var link = bindings.at(source.getBlockPos());
        var station = station(source, bindings, link);
        if (station != null) {
            var present = station.getPresentTrain();
            if (present != null) {
                boolean arrived = link == null || present.graph != null && link.station(present.graph) == station
                    && StationStops.parked(present, station);
                return new Service(present, arrived ? "arrived" : "occupied");
            }
        }
        var imminent = station == null ? null : station.getImminentTrain();
        if (link == null && imminent != null) return approaching(imminent);
        if (link == null && !(source instanceof CallSignEntity)) {
            return new Service(null, station == null ? "unavailable" : "idle");
        }

        var sign = link == null ? source.getBlockPos() : link.sign();
        var pos = GlobalPos.of(level.dimension(), sign);
        var called = TemporaryTrains.find(level, sign);
        var journey = called == null ? null : TemporaryTrains.data(called).skyrail$journey();
        boolean collecting = called != null && NavigationTrips.collecting(called);
        // 停靠记录恢复前，候车列车的占用优先于另一辆正在接近的列车。
        if (!collecting && journey != null && (journey.phase() == Phase.WAITING || journey.phase() == Phase.BOARDING)) {
            return new Service(called, link == null ? "boarding" : "occupied");
        }
        if (link != null) {
            var boarding = NavigationTrips.boardingClaimedTrain(pos, link.track());
            if (boarding != null) return new Service(boarding, "occupied");
            if (imminent != null) return approaching(imminent);
        }
        if (called != null) {
            if (collecting || journey != null && journey.phase() == Phase.APPROACH) return approaching(called);
            return new Service(called, "occupied");
        }
        var inbound = NavigationTrips.inboundTrain(pos);
        if (inbound != null) return approaching(inbound);
        return new Service(null, TemporaryTrains.pending(pos) ? "dispatching" : "idle");
    }

    private static Service approaching(Train train) {
        return new Service(train, SignalControl.waiting(train) ? "waiting_signal" : "approaching");
    }

    public static Component stopStatus(ServerLevel level, BlockEntity source) {
        return text(service(level, source).status());
    }

    public static Component stopTrain(ServerLevel level, BlockEntity source) {
        var train = service(level, source).train();
        return train == null ? text("none") : train.name;
    }

    public static Component signalState(@SuppressWarnings("unused") ServerLevel level, BlockEntity source) {
        if (!(source instanceof SignalBlockEntity signal)) return text("unavailable");
        return text("signal." + signal.getState().name().toLowerCase(Locale.ROOT));
    }

    public static Component stopWait(ServerLevel level, BlockEntity source) {
        var train = service(level, source).train();
        if (train == null) return text("none");
        return Component.translatable("skyrail_on_call.display.seconds", SignalControl.waitTicks(train) / 20);
    }

    private record Section(SignalBoundary boundary, boolean side, SignalEdgeGroup group) {
        boolean chain() {
            return boundary.types.get(side) == SignalType.CROSS_SIGNAL;
        }

        boolean occupied(Train train) {
            return train.occupiedSignalBlocks.containsKey(group.id);
        }

        boolean reserved(Train train) {
            return SignalControl.reserved(train, group) && !occupied(train);
        }

        String state() {
            if (group.trains.stream().anyMatch(this::occupied)) return "section.occupied";
            if (group.reserved != null || group.trains.stream().anyMatch(this::reserved)) return "section.reserved";
            return group.isOccupiedUnless((Train) null) ? "section.crossing" : "section.clear";
        }
    }

    @Nullable
    private static Section section(BlockEntity source) {
        if (!(source instanceof SignalBlockEntity signal)) return null;
        var boundary = signal.getSignal();
        if (boundary == null) return null;
        var pos = signal.getBlockPos();
        boolean side = boundary.blockEntities.get(true).containsKey(pos);
        if (!side && !boundary.blockEntities.get(false).containsKey(pos)) return null;
        var id = boundary.groups.get(side);
        // 信号区段尚未分配时，Create 的组 ID 可以为空。
        //noinspection ConstantValue
        var group = id == null ? null : Create.RAILWAYS.signalEdgeGroups.get(id);
        return group == null ? null : new Section(boundary, side, group);
    }

    private static Component names(Iterable<Train> trains, Predicate<Train> filter) {
        var names = Component.empty();
        for (var train : trains) {
            if (!filter.test(train)) continue;
            if (!names.getSiblings().isEmpty()) names.append(", ");
            names.append(train.name);
        }
        return names.getSiblings().isEmpty() ? text("none") : names;
    }

    public static Component sectionTrain(@SuppressWarnings("unused") ServerLevel level, BlockEntity source) {
        var section = section(source);
        return section == null ? text("unavailable") : names(section.group.trains, section::occupied);
    }

    public static Component reservedTrain(@SuppressWarnings("unused") ServerLevel level, BlockEntity source) {
        var section = section(source);
        if (section == null) return text("unavailable");
        var names = Component.empty();
        for (var train : section.group.trains) {
            if (!section.reserved(train)) continue;
            if (!names.getSiblings().isEmpty()) names.append(", ");
            names.append(SignalControl.reservationName(train, section.group));
        }
        return names.getSiblings().isEmpty() ? text("none") : names;
    }

    public static Component waitingTrain(@SuppressWarnings("unused") ServerLevel level, BlockEntity source) {
        var section = section(source);
        return section == null ? text("unavailable") : names(Create.RAILWAYS.trains.values(),
            train -> SignalControl.waitingAt(train, section.boundary.id, section.side));
    }

    public static Component signalType(@SuppressWarnings("unused") ServerLevel level, BlockEntity source) {
        var section = section(source);
        if (section == null) return text("unavailable");
        return text(section.chain() ? "signal.chain" : "signal.normal");
    }

    public static Component sectionStatus(@SuppressWarnings("unused") ServerLevel level, BlockEntity source) {
        var section = section(source);
        return section == null ? text("unavailable") : text(section.state());
    }

    public static Component signalReason(@SuppressWarnings("unused") ServerLevel level, BlockEntity source) {
        var section = section(source);
        if (section == null) return text("unavailable");
        var details = Component.empty();
        for (var train : Create.RAILWAYS.trains.values()) {
            if (!SignalControl.waitingAt(train, section.boundary.id, section.side)) continue;
            var detail = SignalControl.waitReason(train);
            if (detail == null) continue;
            if (!details.getSiblings().isEmpty()) details.append(", ");
            details.append(train.name).append(" · ").append(detail);
        }
        if (!details.getSiblings().isEmpty()) return details;
        if (section.boundary.isForcedRed(section.side)) return text("signal.forced");
        var state = section.state();
        if (!state.equals("section.clear")) return text(state);
        if (section.chain() && source instanceof SignalBlockEntity signal) {
            return switch (signal.getState()) {
                case RED -> text("signal.downstream");
                case YELLOW -> text("signal.partial");
                case INVALID -> text("signal.invalid");
                default -> text(state);
            };
        }
        return text(state);
    }
}
