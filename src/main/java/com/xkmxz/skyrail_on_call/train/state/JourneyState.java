package com.xkmxz.skyrail_on_call.train.state;

import com.simibubi.create.content.trains.graph.DimensionPalette;
import com.simibubi.create.content.trains.graph.TrackNodeLocation;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;

public final class JourneyState {
    public enum Phase { APPROACH, WAITING, BOARDING, CRUISE, MANUAL, EMPTY }

    private final BlockPos stop;
    private final Direction axis;
    private final int direction;
    private final int arrivalSide;
    private final UUID platform;
    private Phase phase = Phase.APPROACH;
    private long phaseSince;
    private long approachStarted;
    private int trafficWaitTicks;
    private boolean carriedPassenger;
    private int signalWaitTicks;
    private Map<TrackNodeLocation, TrackNodeLocation> exits = Map.of();

    public Map<TrackNodeLocation, TrackNodeLocation> exits() {
        return exits;
    }

    public JourneyState withExits(Map<TrackNodeLocation, TrackNodeLocation> route) {
        exits = Map.copyOf(route);
        return this;
    }

    public JourneyState(BlockPos stop, Direction axis, int direction, long now) {
        this(stop, axis, direction, now, 0);
    }

    public JourneyState(BlockPos stop, Direction axis, int direction, long now, int arrivalSide) {
        this(stop, axis, direction, now, arrivalSide, null);
    }

    public JourneyState(BlockPos stop, Direction axis, int direction, long now, int arrivalSide, UUID platform) {
        this(stop, axis, direction, now, arrivalSide, platform, 0);
    }

    public JourneyState(BlockPos stop, Direction axis, int direction, long now, int arrivalSide, UUID platform,
                        int signalWaitTicks) {
        this.signalWaitTicks = signalWaitTicks;
        this.platform = platform;
        this.stop = stop;
        this.axis = axis;
        this.direction = direction;
        this.arrivalSide = arrivalSide;
        this.phaseSince = now;
        this.approachStarted = now;
    }

    public UUID platform() {
        return platform;
    }

    public BlockPos stop() {
        return stop;
    }

    public Direction axis() {
        return axis;
    }

    public int direction() {
        return direction;
    }

    public boolean graphApproach() {
        return arrivalSide != 0;
    }

    public int arrivalSide() {
        return arrivalSide;
    }

    public Phase phase() {
        return phase;
    }

    public int countSignalWait() {
        return ++signalWaitTicks;
    }

    public long approachAge(long now) {
        return Math.max(0, now - approachStarted);
    }

    public int trafficWaitTicks() {
        return trafficWaitTicks;
    }

    public void pauseApproach(boolean traffic) {
        if (traffic) trafficWaitTicks++;
        phaseSince++;
    }

    public long phaseSince() {
        return phaseSince;
    }

    public boolean carriedPassenger() {
        return carriedPassenger;
    }

    public void markCarriedPassenger() {
        carriedPassenger = true;
    }

    public void enterPhase(Phase next, long now) {
        if (next != Phase.APPROACH) exits = Map.of();
        else {
            approachStarted = now;
            trafficWaitTicks = 0;
        }
        phase = next;
        phaseSince = now;
    }

    public CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        tag.putLong("Stop", stop.asLong());
        tag.putString("Axis", axis.getName());
        tag.putInt("Direction", direction);
        tag.putString("Phase", phase.name());
        tag.putLong("PhaseSince", phaseSince);
        tag.putBoolean("CarriedPassenger", carriedPassenger);
        tag.putInt("ArrivalSide", arrivalSide);
        if (phase == Phase.APPROACH) {
            tag.putLong("ApproachStarted", approachStarted);
            tag.putInt("TrafficWaitTicks", trafficWaitTicks);
            if (signalWaitTicks > 0) tag.putInt("SignalWaitTicks", signalWaitTicks);
        }
        if (platform != null) tag.putUUID("Platform", platform);
        if (!exits.isEmpty()) saveApproachExits(tag);
        return tag;
    }

    private void saveApproachExits(CompoundTag tag) {
        var palette = new DimensionPalette();
        var rows = new ListTag();
        exits.forEach((junction, exit) -> {
            var row = new CompoundTag();
            row.put("Junction", junction.write(palette));
            row.put("Exit", exit.write(palette));
            rows.add(row);
        });
        tag.put("ApproachExits", rows);
        palette.write(tag);
    }

    public static JourneyState load(CompoundTag tag) {
        Direction axis = Direction.byName(tag.getString("Axis"));
        int direction = tag.getInt("Direction");
        if ((axis != Direction.EAST && axis != Direction.SOUTH) || Math.abs(direction) != 1) {
            return null;
        }
        JourneyState journey = new JourneyState(BlockPos.of(tag.getLong("Stop")), axis, direction,
            tag.getLong("PhaseSince"), Integer.signum(tag.getInt("ArrivalSide")),
            tag.hasUUID("Platform") ? tag.getUUID("Platform") : null, Math.max(0, tag.getInt("SignalWaitTicks")));
        try {
            journey.phase = Phase.valueOf(tag.getString("Phase"));
        } catch (IllegalArgumentException ignored) {
            journey.phase = Phase.EMPTY;
        }
        if (tag.contains("ApproachStarted", Tag.TAG_LONG)) {
            journey.approachStarted = Math.min(journey.phaseSince, tag.getLong("ApproachStarted"));
        }
        journey.trafficWaitTicks = Math.max(0, tag.getInt("TrafficWaitTicks"));
        if (journey.phase == Phase.APPROACH && tag.contains("ApproachExits")) {
            var palette = DimensionPalette.read(tag);
            var route = new HashMap<TrackNodeLocation, TrackNodeLocation>();
            for (var entry : tag.getList("ApproachExits", Tag.TAG_COMPOUND)) {
                var row = (CompoundTag) entry;
                route.put(TrackNodeLocation.read(row.getCompound("Junction"), palette),
                    TrackNodeLocation.read(row.getCompound("Exit"), palette));
            }
            journey.withExits(route);
        }
        journey.carriedPassenger = tag.getBoolean("CarriedPassenger");
        return journey;
    }
}
