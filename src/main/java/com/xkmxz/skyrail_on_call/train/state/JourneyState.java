package com.xkmxz.skyrail_on_call.train.state;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;

public final class JourneyState {
    public enum Phase { APPROACH, WAITING, BOARDING, CRUISE, MANUAL, EMPTY }

    private final BlockPos stop;
    private final Direction axis;
    private final int direction;
    private Phase phase = Phase.APPROACH;
    private long phaseSince;
    private boolean carriedPassenger;

    public JourneyState(BlockPos stop, Direction axis, int direction, long now) {
        this.stop = stop;
        this.axis = axis;
        this.direction = direction;
        this.phaseSince = now;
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

    public Phase phase() {
        return phase;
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
        return tag;
    }

    public static JourneyState load(CompoundTag tag) {
        Direction axis = Direction.byName(tag.getString("Axis"));
        int direction = tag.getInt("Direction");
        if ((axis != Direction.EAST && axis != Direction.SOUTH) || Math.abs(direction) != 1) {
            return null;
        }
        JourneyState journey = new JourneyState(BlockPos.of(tag.getLong("Stop")), axis, direction, tag.getLong("PhaseSince"));
        try {
            journey.phase = Phase.valueOf(tag.getString("Phase"));
        } catch (IllegalArgumentException ignored) {
            journey.phase = Phase.EMPTY;
        }
        journey.carriedPassenger = tag.getBoolean("CarriedPassenger");
        return journey;
    }
}
