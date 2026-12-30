package com.xkmxz.skyrail_on_call.item;

import static com.xkmxz.skyrail_on_call.server.train.lifecycle.LoadedChunks.hasLoadedChunk;

import com.xkmxz.skyrail_on_call.block.entity.TrainEditorEntity;
import com.xkmxz.skyrail_on_call.server.train.lifecycle.TrainEditing;
import java.util.List;
import javax.annotation.Nonnull;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.Block;

public final class TrainEditorItem extends BlockItem {
    private static final String SESSION = "TrainEditorSession";
    private static final String STATION = "TrainEditorStation";
    private static final String DIMENSION = "TrainEditorDimension";
    private static final String TARGET = "TrainEditorTarget";
    TrainEditorItem(Block block, Properties properties) {
        super(block, properties);
    }

    @Override
    public void appendHoverText(@Nonnull ItemStack stack, @Nonnull TooltipContext context,
                                @Nonnull List<Component> tooltip, @Nonnull TooltipFlag flag) {
        super.appendHoverText(stack, context, tooltip, flag);
        tooltip.add(label("assignment_tooltip"));
        if (data(stack).hasUUID(SESSION)) tooltip.add(label("assignment_tooltip_bound"));
    }

    @Override
    @Nonnull
    public InteractionResult onItemUseFirst(@Nonnull ItemStack stack, @Nonnull UseOnContext context) {
        var level = context.getLevel();
        var player = context.getPlayer();
        var pos = context.getClickedPos();
        var data = data(stack);
        boolean bind = player != null && player.isShiftKeyDown() && level.getBlockState(pos).is(getBlock());
        if (!bind && !data.hasUUID(SESSION)) return InteractionResult.PASS;
        if (!(player instanceof ServerPlayer caller)) return InteractionResult.sidedSuccess(level.isClientSide);
        var server = caller.serverLevel();
        String dimension = server.dimension().location().toString();
        if (bind) {
            if (server.getBlockEntity(pos) instanceof TrainEditorEntity station) {
                var session = TrainEditing.assignmentSession(caller, station);
                if (session != null) {
                    CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> {
                        tag.putUUID(SESSION, session);
                        tag.putLong(STATION, pos.asLong());
                        tag.putString(DIMENSION, dimension);
                        tag.remove(TARGET);
                    });
                    caller.sendSystemMessage(label("assignment_target"));
                }
            }
            return InteractionResult.CONSUME;
        }
        if (caller.isShiftKeyDown()) {
            CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> {
                tag.remove(SESSION);
                tag.remove(STATION);
                tag.remove(DIMENSION);
                tag.remove(TARGET);
            });
            caller.sendSystemMessage(label("assignment_cancel"));
            return InteractionResult.CONSUME;
        }
        BlockPos stationPos = BlockPos.of(data.getLong(STATION));
        if (!dimension.equals(data.getString(DIMENSION)) || !hasLoadedChunk(server, stationPos)
            || !(server.getBlockEntity(stationPos) instanceof TrainEditorEntity station)
            || !data.getUUID(SESSION).equals(TrainEditing.assignmentSession(caller, station))) {
            caller.sendSystemMessage(label("assignment_rebind"));
            return InteractionResult.FAIL;
        }
        if (data.contains(TARGET, Tag.TAG_LONG)) {
            var target = BlockPos.of(data.getLong(TARGET));
            if (hasLoadedChunk(server, target) && TrainEditing.assignBlock(server, caller, station, target, pos)) {
                CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> tag.remove(TARGET));
            } else if (!hasLoadedChunk(server, target)) {
                caller.sendSystemMessage(label("not_ready"));
            }
        } else if (TrainEditing.assignBlock(server, caller, station, pos, null)) {
            CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> tag.putLong(TARGET, pos.asLong()));
        }
        return InteractionResult.CONSUME;
    }

    private static CompoundTag data(ItemStack stack) {
        return stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
    }

    private static Component label(String key, Object... args) {
        return Component.translatable("skyrail_on_call.train_editor." + key, args);
    }
}
