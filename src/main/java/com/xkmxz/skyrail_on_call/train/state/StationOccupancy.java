package com.xkmxz.skyrail_on_call.train.state;

import net.minecraft.nbt.CompoundTag;

/** Signed displacement of the first bogey from the boarding point, in track blocks. */
public final class StationOccupancy {
    private static final double CLEARANCE = 32;
    private final double rear;
    private final double front;
    private double distance;
    private boolean boarded;
    private boolean released;

    public StationOccupancy(double rear, double front) {
        this.rear = rear;
        this.front = front;
    }

    public boolean released() { return released; }

    public void board() { boarded = true; }

    public boolean move(double travelled) {
        if (!boarded || released || travelled == 0 || !Double.isFinite(travelled)) return false;
        distance += travelled;
        released = distance + rear >= CLEARANCE || distance + front <= -CLEARANCE;
        return true;
    }

    public CompoundTag save() {
        var tag = new CompoundTag();
        tag.putDouble("Rear", rear);
        tag.putDouble("Front", front);
        tag.putDouble("Distance", distance);
        tag.putBoolean("Boarded", boarded);
        tag.putBoolean("Released", released);
        return tag;
    }

    public static StationOccupancy load(CompoundTag tag) {
        var result = new StationOccupancy(tag.getDouble("Rear"), tag.getDouble("Front"));
        result.distance = tag.getDouble("Distance");
        result.boarded = tag.getBoolean("Boarded");
        result.released = tag.getBoolean("Released");
        return result;
    }
}
