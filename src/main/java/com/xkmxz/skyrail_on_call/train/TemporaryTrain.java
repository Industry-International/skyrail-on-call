package com.xkmxz.skyrail_on_call.train;

import net.minecraft.core.GlobalPos;

public interface TemporaryTrain {
    CallJourney skyrail$journey();

    void skyrail$journey(CallJourney journey);

    boolean skyrail$commandSpawned();

    void skyrail$markCommandSpawned();

    GlobalPos skyrail$station();

    void skyrail$station(GlobalPos station);

    long skyrail$emptySince();

    void skyrail$emptySince(long gameTime);
}
