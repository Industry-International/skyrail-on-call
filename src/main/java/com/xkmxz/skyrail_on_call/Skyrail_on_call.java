package com.xkmxz.skyrail_on_call;

import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

@Mod(Skyrail_on_call.ID)
public final class Skyrail_on_call {
    public static final String ID = "skyrail_on_call";
    private static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(ID);
    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(ID);
    private static final DeferredRegister<CreativeModeTab> CREATIVE_TABS =
        DeferredRegister.create(Registries.CREATIVE_MODE_TAB, ID);
    private static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES =
        DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, ID);
    public static final DeferredHolder<Block, CallSignBlock> CALL_SIGN = BLOCKS.register("call_sign",
        () -> new CallSignBlock(BlockBehaviour.Properties.of().mapColor(MapColor.COLOR_CYAN).strength(1.5F).noOcclusion()));
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<CallSignEntity>> CALL_SIGN_ENTITY =
        BLOCK_ENTITIES.register("call_sign", () -> BlockEntityType.Builder.of(CallSignEntity::new, CALL_SIGN.get()).build(null));

    static {
        ITEMS.register("call_sign", () -> new CallSignItem(CALL_SIGN.get(), new Item.Properties()));
        CREATIVE_TABS.register("main", () -> CreativeModeTab.builder()
            .title(Component.translatable("itemGroup.skyrail_on_call.main"))
            .icon(() -> new ItemStack(CALL_SIGN.get()))
            .displayItems((parameters, output) -> output.accept(CALL_SIGN.get()))
            .build());
    }

    public Skyrail_on_call(IEventBus bus, ModContainer container) {
        Config.register(container);
        BLOCKS.register(bus);
        ITEMS.register(bus);
        CREATIVE_TABS.register(bus);
        BLOCK_ENTITIES.register(bus);
        NeoForge.EVENT_BUS.addListener(CallSignCommands::register);
        NeoForge.EVENT_BUS.addListener(TemporaryTrains::tick);
    }
}
