package com.xkmxz.skyrail_on_call.train.state;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.core.BlockPos;

/** Signed displacement of the first bogey from the boarding point, in track blocks. */
public final class StationOccupancy {
    private static final double CLEARANCE = 32;
    private final double rear;
    private final double front;
    private final BlockPos stop;
    private double distance;
    private boolean boarded;
    private boolean released;

    public StationOccupancy(double rear, double front) {
        this(rear, front, null);
    }

    public StationOccupancy(double rear, double front, BlockPos stop) {
        this.stop = stop;
        this.rear = rear;
        this.front = front;
    }

    public boolean holds(BlockPos track) { return !released && track.equals(stop); }

    public boolean isOccupied() { return !released; }

    public void board() { boarded = true; }

    public boolean move(double travelled) {
        if (!boarded || released || travelled == 0 || !Double.isFinite(travelled)) return false;
        distance += travelled;
        released = distance + rear >= CLEARANCE || distance + front <= -CLEARANCE;
        return true;
    }

    public CompoundTag save() {
        var tag = new CompoundTag();
        if (stop != null) tag.putLong("Stop", stop.asLong());
        tag.putDouble("Rear", rear);
        tag.putDouble("Front", front);
        tag.putDouble("Distance", distance);
        tag.putBoolean("Boarded", boarded);
        tag.putBoolean("Released", released);
        return tag;
    }

    public static StationOccupancy load(CompoundTag tag) {
        var result = new StationOccupancy(tag.getDouble("Rear"), tag.getDouble("Front"),
            tag.contains("Stop") ? BlockPos.of(tag.getLong("Stop")) : null);
        result.distance = tag.getDouble("Distance");
        result.boarded = tag.getBoolean("Boarded");
        result.released = tag.getBoolean("Released");
        return result;
    }
}
