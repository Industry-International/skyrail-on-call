package com.xkmxz.skyrail_on_call.server.train.navigation;

import com.xkmxz.skyrail_on_call.train.state.JourneyState;
import java.util.UUID;
import net.minecraft.server.MinecraftServer;

public record CollectionRun(MinecraftServer server, UUID caller, JourneyState waiting, Trip trip) {}
