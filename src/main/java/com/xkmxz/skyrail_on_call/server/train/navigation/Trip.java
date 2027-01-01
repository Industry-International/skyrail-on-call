package com.xkmxz.skyrail_on_call.server.train.navigation;

import com.simibubi.create.Create;
import com.simibubi.create.content.trains.entity.Train;
import com.xkmxz.skyrail_on_call.config.Config;
import com.xkmxz.skyrail_on_call.server.callsign.NavigationStations;
import com.xkmxz.skyrail_on_call.server.train.lifecycle.TemporaryTrains;
import com.xkmxz.skyrail_on_call.server.train.navigation.NavigationTrips.Plan;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainActivity;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainRuntime;
import com.xkmxz.skyrail_on_call.server.train.signal.SignalControl;
import com.xkmxz.skyrail_on_call.server.train.traffic.PassingMove;
import java.util.UUID;
import net.minecraft.core.GlobalPos;
import net.minecraft.network.chat.Component;

public final class Trip {
    public final GlobalPos origin;
    public final GlobalPos target;
    public final Component name;
    UUID train;
    Train instance;
    String phase;
    Plan plan;
    GlobalPos destinationSign;
    Component failure;
    long deadline;
    int signalWaitTicks;
    int resultTicks = 10 * 20;

    NavigationStations.Station pickup;
    boolean administrator;
    UUID claimant;
    boolean wasPaused;
    boolean remoteCall;
    PassingMove passing;

    public UUID train() {
        return train;
    }

    public String phase() {
        return phase;
    }

    public Plan plan() {
        return plan;
    }

    public GlobalPos destinationSign() {
        return destinationSign;
    }

    public Component failure() {
        return failure;
    }

    public boolean isPassing() {
        return passing != null;
    }

    public void beginPassing(PassingMove move) {
        passing = move;
    }

    public void resume(Plan resumed) {
        plan = resumed;
        passing = null;
    }

    void bind(Train instance) {
        this.instance = instance;
        train = instance == null ? null : instance.id;
    }

    public boolean boundTo(Train train) {
        return instance == train;
    }

    public Train currentTrain() {
        return instance != null && Create.RAILWAYS.trains.get(train) == instance ? instance : null;
    }

    public boolean missingTrainOwnedBy(UUID owner) {
        return instance != null && currentTrain() == null
            && owner.equals(TemporaryTrains.data(instance).skyrail$claimant());
    }

    public boolean available() {
        return train == null || currentTrain() != null;
    }

    boolean signalTimeout(Train train) {
        return (phase.equals("pickup") || remoteCall && phase.equals("travel"))
            && followingPlan(train) && SignalControl.stoppedAtSignal(train)
            && ++signalWaitTicks >= Config.maxWaitTicks();
    }

    public String passingStatus() {
        if (passing == null) return "";
        return passing.parked() ? "passing_wait" : "retreat";
    }

    boolean followingPlan(Train current) {
        if (current == null) return false;
        if (passing == null) return current.navigation.destination == plan.destination();
        if (current.invalid || current.derailed || TrainActivity.hasDriver(current)
            || !plan.destination().isOn(current.graph) || !passing.retreat.destination().isOn(current.graph)) return false;
        return passing.parked() ? current.navigation.destination == null && Math.abs(current.speed) < 0.01
            : current.navigation.destination == passing.retreat.destination();
    }

    Trip(GlobalPos origin, GlobalPos target, Component name, Train train, String phase, long deadline) {
        this.origin = origin;
        this.target = target;
        this.name = name;
        bind(train);
        this.phase = phase;
        this.deadline = deadline;
    }

    public boolean retained() {
        return TrainRuntime.components().navigation.trips().containsValue(this);
    }

    public NavigationStations.Station pickupStation() { return pickup; }

    public boolean approachingPickup() {
        return pickup != null && (phase.equals("pickup") || phase.equals("boarding"));
    }

    public boolean active() {
        return phase.equals("pickup") || phase.equals("preparing") || phase.equals("boarding") || phase.equals("travel");
    }
}
