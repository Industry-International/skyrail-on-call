package com.xkmxz.skyrail_on_call.train.state;

import java.util.UUID;
import net.minecraft.core.GlobalPos;

public interface TemporaryTrain {
    int skyrail$stationStopSeconds();

    boolean skyrail$skipStations();

    boolean skyrail$reverseCruise();

    void skyrail$cruisePreferences(int seconds, boolean skip, boolean reverse);

    String skyrail$templateId();

    void skyrail$templateId(String id);

    UUID skyrail$claimant();

    void skyrail$claimant(UUID owner);

    JourneyState skyrail$journey();

    void skyrail$journey(JourneyState journey);

    boolean skyrail$commandSpawned();

    void skyrail$markCommandSpawned();

    StationOccupancy skyrail$occupancy();

    void skyrail$occupancy(StationOccupancy occupancy);

    GlobalPos skyrail$station();

    void skyrail$station(GlobalPos station);

    long skyrail$emptySince();

    void skyrail$emptySince(long gameTime);
}
