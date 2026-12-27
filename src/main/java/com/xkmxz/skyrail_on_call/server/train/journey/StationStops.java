package com.xkmxz.skyrail_on_call.server.train.journey;

import com.simibubi.create.Create;
import com.simibubi.create.content.trains.entity.Train;
import com.xkmxz.skyrail_on_call.config.Config;
import com.xkmxz.skyrail_on_call.server.train.lifecycle.TemporaryTrains;
import com.xkmxz.skyrail_on_call.train.state.JourneyState.Phase;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

public final class StationStops {
    private static final double SAME_PLATFORM = 2.0;
    private static final String TEXT = "skyrail_on_call.station.";
    private static final Map<Train, StationStops> STATES = new HashMap<>();

    record Stop(Vec3 position, Component name, double distance) {}

    private final UUID claimant;
    private int seconds;
    private boolean skip;
    private boolean skipNext;
    private boolean running;
    private Stop bypassed;
    private int bypassDirection;
    private Stop upcoming;
    private Stop holding;
    private long departure;
    private int direction;

    private StationStops(UUID claimant) {
        this.claimant = claimant;
    }

    static StationStops of(Train train) {
        UUID owner = TemporaryTrains.data(train).skyrail$claimant();
        return STATES.compute(train, (key, value) -> value == null || !Objects.equals(value.claimant, owner)
            ? new StationStops(owner) : value);
    }

    public static boolean canRide(ServerPlayer player, Train train) {
        return player.isAlive() && !player.isSpectator() && DriverCruise.isManaged(train)
            && (DriverCruise.isDriving(player, train) || TemporaryTrains.playerTrain(player) == train);
    }

    public static boolean canConfigure(ServerPlayer player, Train train) {
        if (!canRide(player, train)) {
            return false;
        }
        UUID owner = TemporaryTrains.data(train).skyrail$claimant();
        return owner == null ? DriverCruise.allowsPassengerInput(player, train)
            : owner.equals(player.getUUID()) || player.hasPermissions(2);
    }

    public static int seconds(Train train) {
        var state = of(train);
        int value = state.claimant == null ? state.seconds : TemporaryTrains.data(train).skyrail$stationStopSeconds();
        return value > 0 ? value : Config.stationStopSeconds();
    }

    public static boolean skips(Train train) {
        var state = of(train);
        return state.claimant == null ? state.skip : TemporaryTrains.data(train).skyrail$skipStations();
    }

    public static void configure(ServerPlayer player, Train train, int seconds, boolean skip) {
        if (!canConfigure(player, train) || seconds < 1 || seconds > Config.MAX_STATION_STOP_SECONDS) {
            return;
        }
        var state = of(train);
        if (state.claimant == null) {
            state.seconds = seconds;
            state.skip = skip;
        } else {
            TemporaryTrains.data(train).skyrail$stopPreferences(seconds, skip);
            Create.RAILWAYS.markTracksDirty();
        }
        if (skip) {
            state.skipNext = false;
            if (state.holding != null) {
                state.depart();
            }
        }
        player.displayClientMessage(Component.translatable(TEXT + "saved"), true);
    }

    static void skip(ServerPlayer player, Train train) {
        var state = of(train);
        var journey = TemporaryTrains.data(train).skyrail$journey();
        if (!canRide(player, train) || !DriverCruise.allowsPassengerInput(player, train)
            || !(DriverCruise.gear(train) > 0 || journey != null && journey.phase() == Phase.CRUISE)) {
            return;
        }
        if (state.holding != null) {
            state.depart();
            player.displayClientMessage(Component.translatable(TEXT + "depart"), true);
        } else if (!skips(train)) {
            state.skipNext = true;
            player.displayClientMessage(Component.translatable(TEXT + "skip_next"), true);
        }
    }

    boolean waiting(Train train, ServerLevel level, int direction, Vec3 front) {
        boolean changedDirection = running && this.direction != direction;
        if (changedDirection) {
            cancelStop();
            bypassed = null;
        }
        this.direction = direction;
        running = true;
        if (bypassed != null && (bypassDirection != direction
            || bypassed.position().distanceToSqr(front) > 16 && bypassed.distance() <= 0)) {
            bypassed = null;
        }
        if (holding == null) {
            return false;
        }
        if (skips(train) || level.getGameTime() >= departure) {
            depart();
            return false;
        }
        return true;
    }

    boolean accepts(Stop stop) {
        return bypassed == null || bypassed.position().distanceToSqr(stop.position()) > SAME_PLATFORM * SAME_PLATFORM;
    }

    double limit(Train train, ServerLevel level, Stop stop, double clearDistance) {
        upcoming = stop;
        if (stop == null || stop.distance() > clearDistance) {
            return Double.POSITIVE_INFINITY;
        }
        if (skipNext) {
            if (stop.distance() <= Math.max(0.12, Math.abs(train.speed) + 0.05)) {
                skipNext = false;
                bypass(stop);
            }
            return Double.POSITIVE_INFINITY;
        }
        if (stop.distance() > 0.02) {
            return stop.distance();
        }
        holding = stop;
        departure = level.getGameTime() + 20L * seconds(train);
        return 0;
    }

    void leaveOrigin(Vec3 position, int direction) {
        this.direction = direction;
        bypass(new Stop(position, Component.empty(), 0));
    }

    private void bypass(Stop stop) {
        bypassed = new Stop(stop.position(), stop.name(), 0);
        bypassDirection = direction;
    }

    private void depart() {
        bypass(holding);
        holding = null;
        upcoming = null;
    }

    private void cancelStop() {
        holding = null;
        upcoming = null;
        skipNext = false;
    }

    static void tick(Train train, boolean occupied, boolean driving) {
        var state = STATES.get(train);
        if (state == null) {
            return;
        }
        var journey = TemporaryTrains.data(train).skyrail$journey();
        if (state.claimant == null && !occupied && !driving
            && (journey == null || journey.phase() == Phase.EMPTY || journey.phase() == Phase.MANUAL)) {
            STATES.remove(train);
        } else if (DriverCruise.gear(train) <= 0 && (journey == null || journey.phase() != Phase.CRUISE)) {
            state.cancelStop();
            state.running = false;
        }
    }

    static Component status(Train train, long now) {
        var state = STATES.get(train);
        if (state == null || !state.running) {
            return null;
        }
        if (state.holding != null) {
            return Component.translatable(TEXT + "holding", state.holding.name(),
                Math.max(0, (state.departure - now + 19) / 20));
        }
        if (skips(train)) {
            return Component.translatable(TEXT + "continuous");
        }
        if (state.skipNext) {
            return Component.translatable(TEXT + "skip_next");
        }
        return state.upcoming == null ? null : Component.translatable(TEXT + "approach", state.upcoming.name());
    }

    static void clean() {
        STATES.keySet().removeIf(train -> !DriverCruise.isManaged(train));
    }

    static void reset() {
        STATES.clear();
    }
}
