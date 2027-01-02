package com.xkmxz.skyrail_on_call.block;

import com.simibubi.create.AllBlocks;
import com.simibubi.create.api.behaviour.display.DisplaySource;
import com.simibubi.create.api.registry.CreateRegistries;
import com.simibubi.create.content.redstone.displayLink.DisplayLinkContext;
import com.simibubi.create.content.redstone.displayLink.source.SingleLineDisplaySource;
import com.simibubi.create.content.redstone.displayLink.target.DisplayTargetStats;
import com.xkmxz.skyrail_on_call.Skyrail_on_call;
import com.xkmxz.skyrail_on_call.server.callsign.RailDisplayData;
import java.util.function.BiFunction;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.neoforge.registries.DeferredRegister;

public final class RailDisplaySource extends SingleLineDisplaySource {
    private final BiFunction<ServerLevel, BlockEntity, Component> reader;
    private final int refreshTicks;

    private RailDisplaySource(BiFunction<ServerLevel, BlockEntity, Component> reader) {
        this(reader, 20);
    }

    private RailDisplaySource(BiFunction<ServerLevel, BlockEntity, Component> reader, int refreshTicks) {
        this.reader = reader;
        this.refreshTicks = refreshTicks;
    }

    public static void register(IEventBus bus) {
        DeferredRegister<DisplaySource> sources = DeferredRegister.create(CreateRegistries.DISPLAY_SOURCE, Skyrail_on_call.ID);
        var name = sources.register("stop_name", () -> new RailDisplaySource(RailDisplayData::stopName));
        var status = sources.register("stop_status", () -> new RailDisplaySource(RailDisplayData::stopStatus, 10));
        var train = sources.register("stop_train", () -> new RailDisplaySource(RailDisplayData::stopTrain, 10));
        var signal = sources.register("signal_state", () -> new RailDisplaySource(RailDisplayData::signalState));
        var section = sources.register("section_train", () -> new RailDisplaySource(RailDisplayData::sectionTrain));
        var wait = sources.register("stop_wait", () -> new RailDisplaySource(RailDisplayData::stopWait));
        var type = sources.register("signal_type", () -> new RailDisplaySource(RailDisplayData::signalType));
        var state = sources.register("section_status", () -> new RailDisplaySource(RailDisplayData::sectionStatus));
        var reserved = sources.register("reserved_train", () -> new RailDisplaySource(RailDisplayData::reservedTrain));
        var waiting = sources.register("waiting_train", () -> new RailDisplaySource(RailDisplayData::waitingTrain));
        var reason = sources.register("signal_reason", () -> new RailDisplaySource(RailDisplayData::signalReason));
        sources.register(bus);
        bus.addListener((FMLCommonSetupEvent event) -> event.enqueueWork(() -> {
            for (var source : java.util.List.of(name, status, train, wait)) {
                BY_BLOCK.add(CallSigns.CALL_SIGN.get(), source.get());
                BY_BLOCK.add(AllBlocks.TRACK_STATION.get(), source.get());
            }
            for (var source : java.util.List.of(signal, type, state, section, reserved, waiting, reason)) {
                BY_BLOCK.add(AllBlocks.TRACK_SIGNAL.get(), source.get());
            }
        }));
    }

    @Override
    public Component getName() {
        return Component.translatable("skyrail_on_call.display.source." + getTranslationKey());
    }

    @Override
    protected MutableComponent provideLine(DisplayLinkContext context, DisplayTargetStats stats) {
        //noinspection resource
        if (!(context.level() instanceof ServerLevel level)) return Component.empty();
        var source = context.getSourceBlockEntity();
        return source == null ? Component.literal("-") : reader.apply(level, source).copy();
    }

    @Override
    protected boolean allowsLabeling(DisplayLinkContext context) {
        return true;
    }

    @Override
    public int getPassiveRefreshTicks() {
        return refreshTicks;
    }
}
