package com.xkmxz.skyrail_on_call.server.train.navigation;

import com.xkmxz.skyrail_on_call.train.state.JourneyState;
import java.util.UUID;

public record CollectionRun(UUID caller, JourneyState waiting, Trip trip) {}
