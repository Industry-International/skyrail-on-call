package com.xkmxz.skyrail_on_call;

import com.xkmxz.skyrail_on_call.block.CallSigns;
import com.xkmxz.skyrail_on_call.config.Config;
import com.xkmxz.skyrail_on_call.config.TrainNames;
import com.xkmxz.skyrail_on_call.server.command.CallSignCommands;
import com.xkmxz.skyrail_on_call.server.menu.ClaimMenuTypes;
import com.xkmxz.skyrail_on_call.server.menu.ClaimSearchPayload;
import com.xkmxz.skyrail_on_call.server.train.lifecycle.TemporaryTrains;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;

@Mod(Skyrail_on_call.ID)
public final class Skyrail_on_call {
    public static final String ID = "skyrail_on_call";

    public Skyrail_on_call(IEventBus bus, ModContainer container) {
        Config.register(container);
        CallSigns.register(bus);
        ClaimMenuTypes.register(bus);
        bus.addListener(ClaimSearchPayload::register);
        NeoForge.EVENT_BUS.addListener(CallSignCommands::register);
        NeoForge.EVENT_BUS.addListener(TrainNames::load);
        NeoForge.EVENT_BUS.addListener(TemporaryTrains::tick);
    }
}
