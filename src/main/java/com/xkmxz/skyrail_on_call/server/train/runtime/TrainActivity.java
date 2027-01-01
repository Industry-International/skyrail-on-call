package com.xkmxz.skyrail_on_call.server.train.runtime;

import com.simibubi.create.content.trains.entity.Train;
import com.xkmxz.skyrail_on_call.server.train.driving.DriverCruise;
import com.xkmxz.skyrail_on_call.server.train.lifecycle.TemporaryTrains;
import com.xkmxz.skyrail_on_call.server.train.navigation.NavigationTrips;
import com.xkmxz.skyrail_on_call.train.state.JourneyState.Phase;
import com.xkmxz.skyrail_on_call.train.state.JourneyState;

/** 运行状态按需读取。驾驶员、巡航和导航可以同时存在。 */
public final class TrainActivity {
    enum Navigation { NONE, CREATE, SKYRAIL }

    private TrainActivity() {}

    static Navigation navigation(Train train) {
        if (NavigationTrips.reserves(train)) return Navigation.SKYRAIL;
        return train.navigation.destination == null ? Navigation.NONE : Navigation.CREATE;
    }

    public static boolean onTrack(Train train) {
        return !train.invalid && !train.derailed && train.graph != null;
    }

    public static boolean hasDriver(Train train) {
        for (var carriage : train.carriages) {
            var entity = carriage.anyAvailableEntity();
            if (entity != null && entity.getControllingPlayer().isPresent()) return true;
        }
        return false;
    }

    /** 云轨任务在等候和退让期间可能暂时没有 Create 目的地。 */
    public static boolean isNavigating(Train train) {
        return navigation(train) != Navigation.NONE;
    }

    public static boolean isApproaching(Train train) {
        var journey = TemporaryTrains.data(train).skyrail$journey();
        return journey != null && journey.phase() == Phase.APPROACH;
    }

    public static boolean isCruising(Train train) {
        return isCruising(DriverCruise.gear(train), TemporaryTrains.data(train).skyrail$journey());
    }

    public static boolean isCruising(int gear, JourneyState journey) {
        return gear > 0 || journey != null && journey.phase() == Phase.CRUISE;
    }
}
