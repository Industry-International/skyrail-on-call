package com.xkmxz.skyrail_on_call.block;

import com.xkmxz.skyrail_on_call.Skyrail_on_call;
import com.xkmxz.skyrail_on_call.block.entity.CallSignEntity;
import com.xkmxz.skyrail_on_call.item.SkyrailItems;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

public final class CallSigns {
    private static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(Skyrail_on_call.ID);
    private static final DeferredRegister<CreativeModeTab> CREATIVE_TABS =
        DeferredRegister.create(Registries.CREATIVE_MODE_TAB, Skyrail_on_call.ID);
    private static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES =
        DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, Skyrail_on_call.ID);
    public static final DeferredHolder<Block, ? extends Block> CALL_SIGN = BLOCKS.register("call_sign",
        () -> new CallSignBlock(BlockBehaviour.Properties.of().mapColor(MapColor.COLOR_CYAN).strength(1.5F).noOcclusion()));
    // 模组方块实体没有原版 DataFixer 类型。
    @SuppressWarnings("DataFlowIssue")
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<CallSignEntity>> CALL_SIGN_ENTITY =
        BLOCK_ENTITIES.register("call_sign", () -> BlockEntityType.Builder.of(CallSignEntity::new, CALL_SIGN.get()).build(null));
    public static final DeferredHolder<Block, TrainEditorBlock> TRAIN_EDITOR = BLOCKS.register("train_editor",
        () -> new TrainEditorBlock(BlockBehaviour.Properties.of().mapColor(MapColor.COLOR_CYAN).strength(2, 1200).noOcclusion()
            .pushReaction(net.minecraft.world.level.material.PushReaction.BLOCK)));
    public static final DeferredHolder<Block, ? extends Block> SIMURAIL_DRIVER_CONSOLE =
        BLOCKS.register("simurail_driver_console", () -> new SimurailDriverConsoleBlock(
            BlockBehaviour.Properties.of().mapColor(MapColor.COLOR_CYAN).strength(2).noOcclusion()));
    @SuppressWarnings("DataFlowIssue")
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<com.xkmxz.skyrail_on_call.block.entity.TrainEditorEntity>>
        TRAIN_EDITOR_ENTITY = BLOCK_ENTITIES.register("train_editor", () -> BlockEntityType.Builder.of(
            com.xkmxz.skyrail_on_call.block.entity.TrainEditorEntity::new, TRAIN_EDITOR.get()).build(null));

    static {
        CREATIVE_TABS.register("main", () -> CreativeModeTab.builder()
            .title(Component.translatable("itemGroup.skyrail_on_call.main"))
            .icon(() -> new ItemStack(CALL_SIGN.get()))
            .displayItems((parameters, output) -> {
                output.accept(SkyrailItems.CALL_SIGN.get());
                output.accept(SkyrailItems.TRAIN_EDITOR.get());
                output.accept(SkyrailItems.SIMURAIL_DRIVER_CONSOLE.get());
                output.accept(SkyrailItems.TRAIN_EXPANSION_TOOL.get());
                output.accept(SkyrailItems.TRAIN_REGISTER.get());
                if (parameters.hasPermissions()) {
                    output.accept(SkyrailItems.TRAIN_REGISTRY_MANAGER.get());
                    output.accept(SkyrailItems.TRAIN_COLLECTOR.get());
                }
            })
            .build());
    }

    public static void register(IEventBus bus) {
        BLOCKS.register(bus);
        SkyrailItems.register(bus);
        CREATIVE_TABS.register(bus);
        BLOCK_ENTITIES.register(bus);
    }

    private CallSigns() {
    }
}
