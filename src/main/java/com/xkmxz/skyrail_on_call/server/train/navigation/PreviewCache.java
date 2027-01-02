package com.xkmxz.skyrail_on_call.server.train.navigation;

import static com.xkmxz.skyrail_on_call.server.train.lifecycle.LoadedChunks.hasLoadedChunk;

import com.simibubi.create.Create;
import com.simibubi.create.content.trains.entity.Train;
import com.simibubi.create.content.trains.entity.TravellingPoint;
import com.simibubi.create.content.trains.graph.TrackEdge;
import com.simibubi.create.content.trains.graph.TrackGraph;
import com.xkmxz.skyrail_on_call.config.Config;
import com.xkmxz.skyrail_on_call.config.TrainGeneration;
import com.xkmxz.skyrail_on_call.server.callsign.NavigationStations.Station;
import com.xkmxz.skyrail_on_call.server.callsign.StationBindings;
import com.xkmxz.skyrail_on_call.server.train.journey.CallJourney;
import com.xkmxz.skyrail_on_call.server.train.lifecycle.TemporaryTrains;
import com.xkmxz.skyrail_on_call.server.train.lifecycle.TemporaryTrains.NavigationCall;
import com.xkmxz.skyrail_on_call.server.train.lifecycle.TrainPlacement;
import com.xkmxz.skyrail_on_call.server.train.navigation.NavigationTrips.Plan;
import com.xkmxz.skyrail_on_call.server.train.signal.SignalControl.TrackRevision;
import com.xkmxz.skyrail_on_call.train.template.TrainTemplates;
import java.util.List;
import net.minecraft.core.GlobalPos;
import net.minecraft.server.level.ServerPlayer;

/** 仅供当前菜单的预检使用。缓存命中不延长有效期，发车时仍走原有校验。 */
public final class PreviewCache {
    private static final int LIFETIME = 40;
    private Entry last;

    private record Wheel(TrackEdge edge, double position) {
        Wheel(TravellingPoint point) {
            this(point.edge, point.position);
        }
    }

    private record Position(Train train, Wheel front, Wheel rear, int cars, List<Integer> spacing,
                            boolean rearCab, boolean doubleEnded) {}

    private record Spawn(Station pickup, Wheel anchor, StationBindings.Link binding, TrainGeneration generation,
                         long templateRevision) {}

    private record Key(TrackGraph graph, long revision, int checksum, GlobalPos target, GlobalPos sign,
                       StationBindings.Link binding, boolean loaded, Position position, Spawn spawn) {}

    private record Entry(int tick, Key key, Plan plan, NavigationCall call) {
        boolean matches(int now, Key requested) {
            return now - tick < LIFETIME && key.equals(requested)
                && plan.destination().isOn(key.graph) && plan.station().isOn(key.graph);
        }
    }

    public void clear() {
        last = null;
    }

    public int size() {
        return last == null ? 0 : 1;
    }

    private static Key key(ServerPlayer player, TrackGraph graph, GlobalPos target, GlobalPos sign,
                           Position position, Spawn spawn) {
        var level = player.server.getLevel(target.dimension());
        if (level == null || Create.RAILWAYS.trackNetworks.get(graph.id) != graph) return null;
        var binding = sign == null ? null : StationBindings.get(level).at(sign.pos());
        return new Key(graph, ((TrackRevision) graph).skyrail$revision(), graph.getChecksum(), target, sign,
            binding, sign != null && hasLoadedChunk(level, target.pos()), position, spawn);
    }

    public Plan existing(ServerPlayer player, Train train, GlobalPos target, GlobalPos sign) {
        if (train == null || train.invalid || train.derailed || train.graph == null || train.carriages.isEmpty()) {
            clear();
            return null;
        }
        if (train.speed != 0) {
            clear();
            return NavigationTrips.plan(player.server, train, target, sign);
        }
        var position = new Position(train, new Wheel(CallJourney.front(train, 1)), new Wheel(CallJourney.front(train, -1)),
            train.carriages.size(), List.copyOf(train.carriageSpacing), NavigationTrips.hasRearCab(train), train.doubleEnded);
        var requested = key(player, train.graph, target, sign, position, null);
        int tick = player.server.getTickCount();
        if (last != null && last.matches(tick, requested)) return last.plan;
        var plan = NavigationTrips.plan(player.server, train, target, sign, position.rearCab);
        last = plan == null || requested == null ? null : new Entry(tick, requested, plan, null);
        return plan;
    }

    public NavigationCall spawn(ServerPlayer player, Station pickup, Station destination) {
        if (destination == null) return null;
        var anchor = TrainPlacement.stopAnchor(player.serverLevel(), pickup.sign(), pickup.track());
        if (anchor == null) {
            clear();
            return null;
        }
        var binding = StationBindings.get(player.serverLevel()).at(pickup.sign().pos());
        var spawn = new Spawn(pickup, new Wheel(anchor.point()), binding, Config.generation(), TrainTemplates.revision());
        var requested = key(player, anchor.graph(), destination.target(), destination.sign(), null, spawn);
        int tick = player.server.getTickCount();
        if (last != null && last.call != null && last.matches(tick, requested)
            && anchor.allows(last.call.arrivalSide())) return last.call;
        var call = TemporaryTrains.previewNavigation(player, pickup.sign(), pickup.track(), destination);
        last = call == null || requested == null ? null : new Entry(tick, requested, call.plan(), call);
        return call;
    }
}
