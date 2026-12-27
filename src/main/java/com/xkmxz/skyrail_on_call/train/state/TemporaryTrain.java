package com.xkmxz.skyrail_on_call.train.state;

import java.util.UUID;
import net.minecraft.core.GlobalPos;

public interface TemporaryTrain {
    UUID skyrail$claimant();

    void skyrail$claimant(UUID owner);

    JourneyState skyrail$journey();

    void skyrail$journey(JourneyState journey);

    boolean skyrail$commandSpawned();

    void skyrail$markCommandSpawned();

    GlobalPos skyrail$station();

    void skyrail$station(GlobalPos station);

    long skyrail$emptySince();

    void skyrail$emptySince(long gameTime);
}
