package com.xkmxz.skyrail_on_call;

import com.xkmxz.skyrail_on_call.server.train.runtime.TrainRuntime;
import com.xkmxz.skyrail_on_call.block.CallSigns;
import com.xkmxz.skyrail_on_call.block.RailDisplaySource;
import com.xkmxz.skyrail_on_call.config.Config;
import com.xkmxz.skyrail_on_call.config.TrainNames;
import com.xkmxz.skyrail_on_call.server.callsign.BindingActions;
import com.xkmxz.skyrail_on_call.server.callsign.BindingSelection;
import com.xkmxz.skyrail_on_call.server.command.CallSignCommands;
import com.xkmxz.skyrail_on_call.server.menu.ClaimMenuTypes;
import com.xkmxz.skyrail_on_call.server.menu.ClaimSearchPayload;
import com.xkmxz.skyrail_on_call.server.menu.NavigationPayload;
import com.xkmxz.skyrail_on_call.server.menu.TrainSettingsPayload;
import com.xkmxz.skyrail_on_call.server.menu.TrainCapturePayload;
import com.xkmxz.skyrail_on_call.server.menu.TrainEditorPayload;
import com.xkmxz.skyrail_on_call.server.train.capture.TrainCaptureCornerPayload;
import com.xkmxz.skyrail_on_call.server.train.lifecycle.TrainExpansionCornerPayload;
import com.xkmxz.skyrail_on_call.server.train.journey.StationInputPayload;
import com.xkmxz.skyrail_on_call.server.train.journey.CruiseInputPayload;
import com.xkmxz.skyrail_on_call.server.train.journey.DriverCruise;
import com.xkmxz.skyrail_on_call.server.train.journey.PhysicsDrivePayload;
import com.xkmxz.skyrail_on_call.server.train.journey.PhysicsDriving;
import com.xkmxz.skyrail_on_call.server.train.lifecycle.TemporaryTrains;
import com.xkmxz.skyrail_on_call.server.train.lifecycle.TrackConnections;
import com.xkmxz.skyrail_on_call.train.template.TrainTemplates;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;

@Mod(Skyrail_on_call.ID)
public final class Skyrail_on_call {
    public static final String ID = "skyrail_on_call";

    public Skyrail_on_call(IEventBus bus, ModContainer container) {
        Config.register(container);
        bus.addListener((FMLCommonSetupEvent event) -> event.enqueueWork(TrainTemplates::installDefault));
        CallSigns.register(bus);
        RailDisplaySource.register(bus);
        ClaimMenuTypes.register(bus);
        bus.addListener(BindingSelection::register);
        bus.addListener(ClaimSearchPayload::register);
        bus.addListener(NavigationPayload::register);
        bus.addListener(CruiseInputPayload::register);
        bus.addListener(StationInputPayload::register);
        bus.addListener(PhysicsDrivePayload::register);
        bus.addListener(TrainSettingsPayload::register);
        bus.addListener(TrainCapturePayload::register);
        bus.addListener(TrainEditorPayload::register);
        bus.addListener(TrainCaptureCornerPayload::register);
        bus.addListener(TrainExpansionCornerPayload::register);
        NeoForge.EVENT_BUS.addListener(CallSignCommands::register);
        NeoForge.EVENT_BUS.addListener(BindingActions::useStationOnBlock);
        NeoForge.EVENT_BUS.addListener(BindingActions::useStationInAir);
        NeoForge.EVENT_BUS.addListener(BindingActions::endpointPlaced);
        NeoForge.EVENT_BUS.addListener(BindingActions::finishPlacements);
        NeoForge.EVENT_BUS.addListener(TrainNames::load);
        NeoForge.EVENT_BUS.addListener(TrackConnections::loaded);
        NeoForge.EVENT_BUS.addListener(TrackConnections::tick);
        NeoForge.EVENT_BUS.addListener(TrackConnections::reset);
        NeoForge.EVENT_BUS.addListener(TrainRuntime::start);
        NeoForge.EVENT_BUS.addListener(TrainRuntime::beforeTick);
        NeoForge.EVENT_BUS.addListener(TrainRuntime::ridersChanged);
        NeoForge.EVENT_BUS.addListener(TrainRuntime::afterTick);
        NeoForge.EVENT_BUS.addListener(TemporaryTrains::reset);
        NeoForge.EVENT_BUS.addListener(DriverCruise::reset);
        NeoForge.EVENT_BUS.addListener(TrainRuntime::stop);
        if (ModList.get().isLoaded("simurail") && ModList.get().isLoaded("sable")) {
            NeoForge.EVENT_BUS.addListener(PhysicsDriving::tick);
            NeoForge.EVENT_BUS.addListener(PhysicsDriving::reset);
        }
    }
}
