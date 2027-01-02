package com.xkmxz.skyrail_on_call.server.train.component;

import com.simibubi.create.content.trains.entity.Train;
import com.xkmxz.skyrail_on_call.server.train.runtime.ComponentLifecycle;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainPhase;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainRuntime;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;

public final class SignalComponents<S extends SignalComponents.Reservation> {
    public SignalComponents(ComponentLifecycle events) {
        events.onDetach(this::detach);
        events.onShutdown(this::close);
    }

    public interface Reservation {
        void withdraw();
        boolean expired();
        boolean stopped();
    }

    private final Map<Train, S> scans = new HashMap<>();

    public S get(Train train) {
        return scans.get(train);
    }

    public void register(Train train, S scan) {
        if (scans.putIfAbsent(train, scan) != null) throw new IllegalStateException("Duplicate signal reservation");
    }

    public void finishTick(Consumer<Train> changed) {
        TrainRuntime.expect(TrainPhase.DRIVING);
        var iterator = scans.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            var scan = entry.getValue();
            if (!scan.expired()) continue;
            var train = entry.getKey();
            scan.withdraw();
            iterator.remove();
            if (scan.stopped()) changed.accept(train);
        }
    }

    public S detach(Train train) {
        var scan = scans.remove(train);
        if (scan != null) scan.withdraw();
        return scan;
    }

    private void close() {
        scans.values().forEach(Reservation::withdraw);
        scans.clear();
    }
}
