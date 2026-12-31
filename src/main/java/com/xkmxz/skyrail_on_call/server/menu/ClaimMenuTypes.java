package com.xkmxz.skyrail_on_call.server.menu;

import com.xkmxz.skyrail_on_call.Skyrail_on_call;
import java.util.function.Supplier;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.inventory.MenuType;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.extensions.IMenuTypeExtension;
import net.neoforged.neoforge.registries.DeferredRegister;

public final class ClaimMenuTypes {
    private static final DeferredRegister<MenuType<?>> TYPES =
        DeferredRegister.create(Registries.MENU, Skyrail_on_call.ID);

    public static final Supplier<MenuType<BindingMenu>> BINDING =
        TYPES.register("station_binding", () -> IMenuTypeExtension.create(BindingMenu::new));

    public static final Supplier<MenuType<ClaimPaymentMenu>> PAYMENT =
        TYPES.register("claim_payment", () -> IMenuTypeExtension.create(ClaimPaymentMenu::new));

    public static final Supplier<MenuType<ClaimMenu>> MANAGEMENT =
        TYPES.register("claim_management", () -> IMenuTypeExtension.create(ClaimMenu::new));

    public static final Supplier<MenuType<TrainSettingsMenu>> TRAIN_SETTINGS =
        TYPES.register("train_settings", () -> IMenuTypeExtension.create(TrainSettingsMenu::new));

    public static final Supplier<MenuType<TrainCaptureMenu>> TRAIN_CAPTURE =
        TYPES.register("train_capture", () -> IMenuTypeExtension.create(TrainCaptureMenu::new));

    public static final Supplier<MenuType<TrainEditorMenu>> TRAIN_EDITOR =
        TYPES.register("train_editor", () -> IMenuTypeExtension.create(TrainEditorMenu::new));

    public static final Supplier<MenuType<NavigationMenu>> NAVIGATION =
        TYPES.register("navigation", () -> IMenuTypeExtension.create(NavigationMenu::new));

    public static void register(IEventBus bus) {
        TYPES.register(bus);
    }

    private ClaimMenuTypes() {}
}
