package com.xkmxz.skyrail_on_call.client.config;

import com.xkmxz.skyrail_on_call.Skyrail_on_call;
import com.xkmxz.skyrail_on_call.client.network.ClientSession;
import com.xkmxz.skyrail_on_call.server.config.ConfigPayload;
import com.xkmxz.skyrail_on_call.client.screen.ModConfigScreen;
import com.xkmxz.skyrail_on_call.client.screen.PerformanceScreen;
import com.xkmxz.skyrail_on_call.server.train.network.DiagnosticsPayload;
import com.xkmxz.skyrail_on_call.server.train.network.GenerationPayload;
import com.xkmxz.skyrail_on_call.server.train.network.MonitorPayload;
import com.xkmxz.skyrail_on_call.server.train.network.CachePayload;
import com.xkmxz.skyrail_on_call.server.train.network.MemoryPayload;
import com.xkmxz.skyrail_on_call.server.train.network.PreviewPayload;
import com.xkmxz.skyrail_on_call.server.train.network.TrafficPayload;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;
import net.neoforged.neoforge.common.ModConfigSpec;

@Mod(value = Skyrail_on_call.ID, dist = Dist.CLIENT)
public final class ClientConfig {
    private static final ModConfigSpec SPEC;
    private static final ModConfigSpec.BooleanValue MODERN_UI_TEXT;
    private static final ModConfigSpec.BooleanValue LDLIB2_NAVIGATION;

    static {
        var builder = new ModConfigSpec.Builder();
        builder.push("compatibility");
        MODERN_UI_TEXT = builder.comment("Use Modern UI's cached text layout for station navigation when available.")
            .define("modernUiNavigationText", true);
        LDLIB2_NAVIGATION = builder.comment("Use enhanced navigation controls when a supported LDLib2 version is installed.")
            .define("ldlib2NavigationControls", true);
        builder.pop();
        SPEC = builder.build();
    }

    public ClientConfig(ModContainer container) {
        ConfigPayload.setClientHandler(ClientSession::receiveConfig);
        GenerationPayload.setClientHandler(ModConfigScreen::receiveGeneration, ModConfigScreen::receiveGenerationSaved,
            ModConfigScreen::receiveGenerationWeights);
        MonitorPayload.setClientHandler(PerformanceScreen::receive);
        CachePayload.setClientHandler(PerformanceScreen::receiveCache);
        MemoryPayload.setClientHandler(PerformanceScreen::receiveMemory);
        PreviewPayload.setClientHandler(PerformanceScreen::receivePreview);
        DiagnosticsPayload.setClientHandler(PerformanceScreen::receiveDiagnostics);
        TrafficPayload.setClientHandler(PerformanceScreen::receiveTraffic, PerformanceScreen::receiveUpdate);
        container.registerConfig(ModConfig.Type.CLIENT, SPEC, Skyrail_on_call.ID + "/client.toml");
        container.registerExtensionPoint(IConfigScreenFactory.class,
            (mod, parent) -> new ModConfigScreen(parent));
    }

    public static boolean modernUiNavigationText() {
        return SPEC.isLoaded() ? MODERN_UI_TEXT.get() : MODERN_UI_TEXT.getDefault();
    }

    public static void setModernUiNavigationText(boolean enabled) {
        MODERN_UI_TEXT.set(enabled);
        SPEC.save();
    }

    public static boolean ldlib2NavigationControls() {
        return SPEC.isLoaded() ? LDLIB2_NAVIGATION.get() : LDLIB2_NAVIGATION.getDefault();
    }

    public static void setLdlib2NavigationControls(boolean enabled) {
        LDLIB2_NAVIGATION.set(enabled);
        SPEC.save();
    }
}
