package com.xkmxz.skyrail_on_call.train;

import net.minecraft.core.GlobalPos;

public interface TemporaryTrain {
    GlobalPos skyrail$station();

    void skyrail$station(GlobalPos station);

    long skyrail$emptySince();

    void skyrail$emptySince(long gameTime);
}
