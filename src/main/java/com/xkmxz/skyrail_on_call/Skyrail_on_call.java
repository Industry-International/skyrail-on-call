package com.xkmxz.skyrail_on_call;

import com.xkmxz.skyrail_on_call.block.CallSigns;
import com.xkmxz.skyrail_on_call.block.RailDisplaySource;
import com.xkmxz.skyrail_on_call.config.Config;
import com.xkmxz.skyrail_on_call.config.TrainNames;
import com.xkmxz.skyrail_on_call.network.NetworkRegistry;
import com.xkmxz.skyrail_on_call.server.callsign.BindingActions;
import com.xkmxz.skyrail_on_call.server.command.CallSignCommands;
import com.xkmxz.skyrail_on_call.server.menu.ClaimMenuTypes;
import com.xkmxz.skyrail_on_call.server.train.lifecycle.TrackConnections;
import com.xkmxz.skyrail_on_call.server.train.physics.PhysicsDriving;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainRuntime;
import com.xkmxz.skyrail_on_call.train.template.TrainTemplates;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.neoforge.common.NeoForge;

@Mod(Skyrail_on_call.ID)
public final class Skyrail_on_call {
    public static final String ID = "skyrail_on_call";

    public Skyrail_on_call(IEventBus bus, ModContainer container) {
        Config.register(container);
        bus.addListener(Config::loaded);
        bus.addListener(Config::reloaded);
        bus.addListener((FMLCommonSetupEvent event) -> event.enqueueWork(TrainTemplates::installDefault));
        CallSigns.register(bus);
        RailDisplaySource.register(bus);
        ClaimMenuTypes.register(bus);
        bus.addListener(NetworkRegistry::register);
        NeoForge.EVENT_BUS.addListener(CallSignCommands::register);
        NeoForge.EVENT_BUS.addListener(BindingActions::useStationOnBlock);
        NeoForge.EVENT_BUS.addListener(BindingActions::useStationInAir);
        NeoForge.EVENT_BUS.addListener(BindingActions::endpointPlaced);
        NeoForge.EVENT_BUS.addListener(BindingActions::finishPlacements);
        NeoForge.EVENT_BUS.addListener(TrainNames::load);
        NeoForge.EVENT_BUS.addListener(TrackConnections::loaded);
        NeoForge.EVENT_BUS.addListener(TrainRuntime::start);
        NeoForge.EVENT_BUS.addListener(TrainRuntime::beforeTick);
        NeoForge.EVENT_BUS.addListener(TrainRuntime::ridersChanged);
        NeoForge.EVENT_BUS.addListener(TrainRuntime::logout);
        NeoForge.EVENT_BUS.addListener(TrainRuntime::unload);
        NeoForge.EVENT_BUS.addListener(TrainRuntime::afterTick);
        NeoForge.EVENT_BUS.addListener(TrainRuntime::stopping);
        NeoForge.EVENT_BUS.addListener(TrainRuntime::stop);
        if (ModList.get().isLoaded("simurail") && ModList.get().isLoaded("sable")) {
            TrainRuntime.registerPhysics(PhysicsDriving::tick, PhysicsDriving::logout, PhysicsDriving::shutdown);
        }
    }
}
