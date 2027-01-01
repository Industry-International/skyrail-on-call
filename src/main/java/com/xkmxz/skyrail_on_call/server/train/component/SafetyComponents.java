package com.xkmxz.skyrail_on_call.server.train.component;

import com.simibubi.create.content.trains.entity.Train;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainIdentity;
import java.util.HashMap;
import java.util.Map;

public final class SafetyComponents {
    public record Contact(Train other, int direction, long lastTick) {}
    public record Warning(boolean stopped, long expires) {}

    private final Map<Train, Contact> contacts = new HashMap<>();
    private final Map<Train, Warning> warnings = new HashMap<>();
    private long tick;

    public Contact contact(Train train) {
        return contacts.get(train);
    }

    public void recordContact(Train train, Train other, int direction) {
        contacts.put(train, new Contact(other, direction, tick));
    }

    public Warning warning(Train train) {
        return warnings.get(train);
    }

    public void warn(Train train, boolean stopped) {
        warnings.put(train, new Warning(stopped, tick + 20));
    }

    public void finishTick() {
        contacts.values().removeIf(contact -> contact.lastTick < tick || !TrainIdentity.isCurrent(contact.other));
        tick++;
        warnings.values().removeIf(warning -> warning.expires <= tick);
    }

    void detach(Train train) {
        contacts.remove(train);
        warnings.remove(train);
    }
}
