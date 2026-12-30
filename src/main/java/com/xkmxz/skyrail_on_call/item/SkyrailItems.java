package com.xkmxz.skyrail_on_call.item;

import com.xkmxz.skyrail_on_call.Skyrail_on_call;
import com.xkmxz.skyrail_on_call.block.CallSigns;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.BlockItem;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

public final class SkyrailItems {
    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(Skyrail_on_call.ID);

    public static final DeferredItem<CallSignItem> CALL_SIGN = ITEMS.register("call_sign",
        () -> new CallSignItem(CallSigns.CALL_SIGN.get(), new Item.Properties()));
    public static final DeferredItem<net.minecraft.world.item.BlockItem> TRAIN_EDITOR = ITEMS.register("train_editor",
        () -> new TrainEditorItem(CallSigns.TRAIN_EDITOR.get(), new Item.Properties()));
    public static final DeferredItem<BlockItem> SIMURAIL_DRIVER_CONSOLE = ITEMS.register("simurail_driver_console",
        () -> new BlockItem(CallSigns.SIMURAIL_DRIVER_CONSOLE.get(), new Item.Properties()));
    public static final DeferredItem<TrainExpansionToolItem> TRAIN_EXPANSION_TOOL = ITEMS.register("train_expansion_tool",
        () -> new TrainExpansionToolItem(new Item.Properties().stacksTo(1)));
    public static final DeferredItem<TrainRegistryItem> TRAIN_REGISTER = ITEMS.register("train_register",
        () -> new TrainRegistryItem(new Item.Properties().stacksTo(1), false));
    public static final DeferredItem<TrainRegistryItem> TRAIN_REGISTRY_MANAGER = ITEMS.register("train_registry_manager",
        () -> new TrainRegistryItem(new Item.Properties().stacksTo(1), true));

    public static final DeferredItem<TrainCollectorItem> TRAIN_COLLECTOR = ITEMS.register("train_collector",
        () -> new TrainCollectorItem(new Item.Properties().stacksTo(1)));

    public static void register(IEventBus bus) {
        ITEMS.register(bus);
    }

    private SkyrailItems() {}
}
