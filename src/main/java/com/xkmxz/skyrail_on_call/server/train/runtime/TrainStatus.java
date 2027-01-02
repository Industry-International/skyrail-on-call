package com.xkmxz.skyrail_on_call.server.train.runtime;

import com.mojang.authlib.GameProfile;
import com.simibubi.create.Create;
import com.simibubi.create.content.trains.entity.Train;
import com.simibubi.create.content.trains.station.GlobalStation;
import com.xkmxz.skyrail_on_call.server.callsign.StationBindings;
import com.xkmxz.skyrail_on_call.server.train.journey.StationStops;
import com.xkmxz.skyrail_on_call.server.train.lifecycle.TemporaryTrains;
import com.xkmxz.skyrail_on_call.server.train.lifecycle.TrainPlacement;
import com.xkmxz.skyrail_on_call.server.train.navigation.NavigationTrips;
import com.xkmxz.skyrail_on_call.server.train.signal.SignalControl;
import com.xkmxz.skyrail_on_call.server.train.traffic.RailTraffic;
import com.xkmxz.skyrail_on_call.train.state.JourneyState.Phase;
import java.util.UUID;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

/** 只读视图。复用运行时索引，乘车、任务和站台状态在查询时读取。 */
public final class TrainStatus {
    private TrainStatus() {}

    public record Movement(boolean journey, boolean running, boolean occupied) {
        public String label(boolean personal) {
            if (journey) return "train_running";
            if (running) return "other_navigation";
            if (occupied) return "train_occupied";
            return personal ? "callable" : "train_available";
        }
    }

    public static Movement movement(Train train) {
        var navigation = TrainActivity.navigation(train);
        return new Movement(navigation == TrainActivity.Navigation.SKYRAIL,
            navigation != TrainActivity.Navigation.NONE, occupied(train));
    }

    public static boolean occupied(Train train) {
        return TemporaryTrains.hasPassengers(train);
    }

    public static String ownerName(MinecraftServer server, Train train) {
        var owner = TemporaryTrains.data(train).skyrail$claimant();
        if (owner == null) return "";
        var cache = server.getProfileCache();
        return cache == null ? owner.toString() : cache.get(owner).map(GameProfile::getName).orElse(owner.toString());
    }

    public static boolean trafficWait(Train train) {
        return RailTraffic.waiting(train);
    }

    public static boolean waitingAt(Train train, UUID boundary, boolean side) {
        return SignalControl.waitingAt(train, boundary, side);
    }

    @Nullable
    public static Component waitReason(Train train) {
        return SignalControl.waitReason(train);
    }

    @Nullable
    public static Component passengerMessage(Train train, long now) {
        return StationStops.status(train, now);
    }

    @Nullable
    public static Train called(GlobalPos sign) {
        for (var train : TrainRuntime.index().atStation(sign)) {
            var data = TemporaryTrains.data(train);
            if (Create.RAILWAYS.trains.get(train.id) == train && TemporaryTrains.isTemporary(data)
                && sign.equals(data.skyrail$station())
                && (data.skyrail$occupancy() == null || data.skyrail$occupancy().isOccupied())) return train;
        }
        return null;
    }

    public static boolean hasCall(GlobalPos sign) {
        return called(sign) != null || TemporaryTrains.pending(sign);
    }

    public static boolean signInUse(GlobalPos sign) {
        return hasCall(sign) || NavigationTrips.usesSign(sign);
    }

    public record Service(@Nullable Train train, String status) {
        public int waitSeconds() {
            return train == null ? 0 : SignalControl.waitTicks(train) / 20;
        }
    }

    public static Service service(ServerLevel level, @Nullable GlobalPos sign, @Nullable BlockPos track,
                                  @Nullable GlobalStation station,
                                  @Nullable StationBindings.Link link) {
        if (station != null) {
            var present = station.getPresentTrain();
            if (present != null) {
                boolean arrived = link == null || present.graph != null && link.station(present.graph) == station
                    && StationStops.parked(present, station);
                return new Service(present, arrived ? "arrived" : "occupied");
            }
        }
        // 任务结束或停靠记录尚未恢复时，只读核对实际轮位，避免触发时刻表和站台预留。
        if (sign != null && track != null) {
            var anchor = TrainPlacement.stopAnchor(level, sign, track);
            if (anchor != null) {
                var parked = StationStops.parkedAt(level, anchor);
                if (parked != null) return new Service(parked, "arrived");
            }
        }
        var imminent = station == null ? null : station.getImminentTrain();
        if (link == null && imminent != null) return approaching(imminent);
        if (sign == null) return new Service(null, station == null ? "unavailable" : "idle");

        var called = called(sign);
        var journey = called == null ? null : TemporaryTrains.data(called).skyrail$journey();
        boolean collecting = called != null && NavigationTrips.collecting(called);
        // 停靠记录恢复前，候车列车的占用优先于另一辆正在接近的列车。
        if (!collecting && journey != null && (journey.phase() == Phase.WAITING || journey.phase() == Phase.BOARDING)) {
            return new Service(called, link == null ? "boarding" : "occupied");
        }
        if (link != null) {
            var boarding = NavigationTrips.boardingClaimedTrain(sign, link.track());
            if (boarding != null) return new Service(boarding, "occupied");
            if (imminent != null) return approaching(imminent);
        }
        if (called != null) {
            if (collecting || journey != null && journey.phase() == Phase.APPROACH) return approaching(called);
            return new Service(called, "occupied");
        }
        var inbound = NavigationTrips.inboundTrain(sign);
        if (inbound != null) return approaching(inbound);
        return new Service(null, TemporaryTrains.pending(sign) ? "dispatching" : "idle");
    }

    private static Service approaching(Train train) {
        return new Service(train, SignalControl.waiting(train) ? "waiting_signal" : "approaching");
    }
}
