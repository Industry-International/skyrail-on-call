package com.xkmxz.skyrail_on_call.server.train.component;

import com.simibubi.create.content.trains.entity.Train;
import com.xkmxz.skyrail_on_call.server.train.safety.TrainSafety;
import java.util.HashMap;
import java.util.Map;

public final class SafetyComponents {
    public final Map<Train, TrainSafety.Contact> contacts = new HashMap<>();
    public final Map<Train, TrainSafety.Warning> warnings = new HashMap<>();
    public long safetyTick;

    void detach(Train train) {
        contacts.remove(train);
        warnings.remove(train);
    }
}
