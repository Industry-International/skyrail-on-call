package com.xkmxz.skyrail_on_call.client.ponder;

import com.xkmxz.skyrail_on_call.Skyrail_on_call;
import com.xkmxz.skyrail_on_call.item.SkyrailItems;
import javax.annotation.Nonnull;
import net.createmod.ponder.api.registration.PonderPlugin;
import net.createmod.ponder.api.registration.PonderSceneRegistrationHelper;
import net.createmod.ponder.foundation.PonderIndex;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;

@EventBusSubscriber(modid = Skyrail_on_call.ID, value = Dist.CLIENT)
public final class SkyrailPonder implements PonderPlugin {
    @SubscribeEvent
    public static void setup(FMLClientSetupEvent event) {
        event.enqueueWork(() -> PonderIndex.addPlugin(new SkyrailPonder()));
    }

    @Override
    @Nonnull
    public String getModId() {
        return Skyrail_on_call.ID;
    }

    @Override
    public void registerScenes(PonderSceneRegistrationHelper<ResourceLocation> scenes) {
        var sign = SkyrailItems.CALL_SIGN.getId();
        var register = SkyrailItems.TRAIN_REGISTER.getId();
        var manager = SkyrailItems.TRAIN_REGISTRY_MANAGER.getId();
        var editor = SkyrailItems.TRAIN_EDITOR.getId();
        var tool = SkyrailItems.TRAIN_EXPANSION_TOOL.getId();
        var console = SkyrailItems.SIMURAIL_DRIVER_CONSOLE.getId();
        var collector = SkyrailItems.TRAIN_COLLECTOR.getId();

        scenes.forComponents(sign)
            .addStoryBoard("railway", RailwayScenes::binding)
            .addStoryBoard("railway", RailwayScenes::platform)
            .addStoryBoard("railway", RailwayScenes::summon)
            .addStoryBoard("railway", RailwayScenes::queue)
            .addStoryBoard("railway", RailwayScenes::maintenance)
            .addStoryBoard("railway", RailwayScenes::display);
        scenes.forComponents(register).addStoryBoard("railway", RailwayScenes::claim);
        scenes.forComponents(manager).addStoryBoard("railway", RailwayScenes::admin);
        scenes.forComponents(register, manager)
            .addStoryBoard("railway", RailwayScenes::remote)
            .addStoryBoard("railway", RailwayScenes::dispatch)
            .addStoryBoard("railway", RailwayScenes::coordinates)
            .addStoryBoard("railway", RailwayScenes::release);
        scenes.forComponents(sign, register, manager)
            .addStoryBoard("railway", RailwayScenes::navigation)
            .addStoryBoard("railway", RailwayScenes::driving)
            .addStoryBoard("railway", RailwayScenes::stops)
            .addStoryBoard("railway", RailwayScenes::onboard)
            .addStoryBoard("railway", RailwayScenes::signals)
            .addStoryBoard("railway", RailwayScenes::passing);
        scenes.forComponents(editor, tool).addStoryBoard("railway", WorkshopScenes::editing);
        scenes.forComponents(editor).addStoryBoard("railway", WorkshopScenes::assignment);
        scenes.forComponents(tool, editor).addStoryBoard("railway", WorkshopScenes::expansion);
        scenes.forComponents(console).addStoryBoard("railway", WorkshopScenes::physics);
        scenes.forComponents(collector)
            .addStoryBoard("railway", WorkshopScenes::capture)
            .addStoryBoard("railway", WorkshopScenes::pack);
        scenes.forComponents(collector, manager).addStoryBoard("railway", WorkshopScenes::generation);
    }
}
