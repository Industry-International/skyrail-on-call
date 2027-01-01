package com.xkmxz.skyrail_on_call.server.train.component;

import com.simibubi.create.content.trains.entity.Train;
import com.xkmxz.skyrail_on_call.server.train.signal.SignalControl;
import java.util.HashMap;
import java.util.Map;

public final class SignalComponents {
    public final Map<Train, SignalControl.Scan> scans = new HashMap<>();

    public void detach(Train train) {
        var scan = scans.remove(train);
        if (scan != null) scan.withdraw();
    }

    void close() {
        scans.values().forEach(SignalControl.Scan::withdraw);
        scans.clear();
    }
}
