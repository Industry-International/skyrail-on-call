package com.xkmxz.skyrail_on_call.item;

import static com.xkmxz.skyrail_on_call.server.train.lifecycle.LoadedChunks.hasLoadedChunk;

import com.xkmxz.skyrail_on_call.block.entity.TrainEditorEntity;
import com.xkmxz.skyrail_on_call.server.train.lifecycle.TrainEditing;
import com.xkmxz.skyrail_on_call.server.menu.TrainEditorMenu;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;

public final class TrainExpansionToolItem extends Item {
    private static final int MIN_AIR_DISTANCE = 1;
    private static final int MAX_AIR_DISTANCE = 16;
    private static final String SESSION = "TrainEditorSession";
    private static final String STATION = "TrainEditorStation";
    private static final String DIMENSION = "TrainEditorDimension";
    private static final String CARRIAGE = "ExpansionCarriage";
    private static final String FIRST = "ExpansionFirst";
    private static final String SECOND = "ExpansionSecond";
    private static final String PREVIEW = "ExpansionPreview";
    private static final String EXCLUDED = "ExpansionExcluded";

    TrainExpansionToolItem(Properties properties) {
        super(properties);
    }

    @Override
    public void appendHoverText(@Nonnull ItemStack stack, @Nonnull TooltipContext context,
                                @Nonnull List<Component> tooltip, @Nonnull TooltipFlag flag) {
        tooltip.add(label("expansion_carriage"));
        tooltip.add(label("expansion_air_hint"));
        tooltip.add(label("expansion_reset_hint"));
    }

    @Override
    @Nonnull
    public InteractionResultHolder<ItemStack> use(@Nonnull Level level, @Nonnull Player player,
                                                 @Nonnull InteractionHand hand) {
        var stack = player.getItemInHand(hand);
        if (player.isSpectator() || !player.isShiftKeyDown() || !data(stack).hasUUID(SESSION)) {
            return InteractionResultHolder.pass(stack);
        }
        if (player instanceof ServerPlayer caller) reset(caller, stack);
        return InteractionResultHolder.sidedSuccess(stack, level.isClientSide);
    }

    @Override
    @Nonnull
    public InteractionResult onItemUseFirst(@Nonnull ItemStack stack, @Nonnull UseOnContext context) {
        var level = context.getLevel();
        var player = context.getPlayer();
        if (player == null || player.isSpectator()) return InteractionResult.PASS;
        if (!(player instanceof ServerPlayer caller)) return InteractionResult.sidedSuccess(level.isClientSide);

        var server = caller.serverLevel();
        var pos = context.getClickedPos();
        var data = data(stack);
        String dimension = server.dimension().location().toString();
        boolean bound = data.hasUUID(SESSION) && data.contains(CARRIAGE, Tag.TAG_INT)
            && dimension.equals(data.getString(DIMENSION));
        BlockPos stationPos = BlockPos.of(data.getLong(STATION));

        if (server.getBlockEntity(pos) instanceof TrainEditorEntity clickedStation) {
            if (bound && !pos.equals(stationPos)) {
                caller.displayClientMessage(label("expansion_wrong_station", stationPos.toShortString()), true);
            } else {
                TrainEditorMenu.open(caller, clickedStation);
            }
            return InteractionResult.CONSUME;
        }

        if (!bound) {
            var target = TrainEditing.findExpansionTarget(server, caller, pos);
            if (target != null) {
                CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> {
                    clearBinding(tag);
                    tag.putUUID(SESSION, target.session());
                    tag.putLong(STATION, target.station().asLong());
                    tag.putString(DIMENSION, dimension);
                    tag.putInt(CARRIAGE, target.carriage());
                });
                caller.displayClientMessage(label("expansion_first", target.carriage() + 1,
                    target.station().toShortString()), true);
            }
            return InteractionResult.CONSUME;
        }

        selectCornerOrAdjustPreview(caller, stack, data, pos);
        return InteractionResult.CONSUME;
    }

    public static boolean canSelectAirCorner(ItemStack stack, Level level) {
        var data = data(stack);
        return data.hasUUID(SESSION) && data.contains(CARRIAGE, Tag.TAG_INT)
            && data.getString(DIMENSION).equals(level.dimension().location().toString())
            && !data.contains(PREVIEW, Tag.TAG_LONG_ARRAY);
    }

    public static double airDistance(Player player, int offset) {
        return Mth.clamp(player.blockInteractionRange() + offset, MIN_AIR_DISTANCE, MAX_AIR_DISTANCE);
    }

    @Nullable
    public static BlockPos airCorner(Player player, int offset) {
        return TrainCollectorItem.airCorner(player, airDistance(player, offset));
    }

    public static void selectAirCorner(ServerPlayer caller, ItemStack stack, int offset) {
        if (caller.isShiftKeyDown()) return;
        if (!canSelectAirCorner(stack, caller.serverLevel())) {
            var data = data(stack);
            if (!data.contains(PREVIEW, Tag.TAG_LONG_ARRAY)) {
                caller.displayClientMessage(label("expansion_carriage"), true);
            }
            return;
        }
        var pos = airCorner(caller, offset);
        if (pos == null) {
            caller.displayClientMessage(label("expansion_air_unavailable"), true);
            return;
        }
        selectCornerOrAdjustPreview(caller, stack, data(stack), pos);
    }

    private static void selectCornerOrAdjustPreview(ServerPlayer caller, ItemStack stack, CompoundTag data,
                                                    BlockPos pos) {
        var server = caller.serverLevel();
        BlockPos stationPos = BlockPos.of(data.getLong(STATION));
        if (!hasLoadedChunk(server, stationPos)) {
            caller.displayClientMessage(label("chunk_unloaded", stationPos.toShortString()), true);
            return;
        }
        if (!(server.getBlockEntity(stationPos) instanceof TrainEditorEntity station)) {
            reset(caller, stack);
            return;
        }
        if (matchesSession(caller, station, stack, data)) handleExpansion(caller, station, stack, data, pos);
    }

    private static boolean matchesSession(ServerPlayer caller, TrainEditorEntity station, ItemStack stack,
                                          CompoundTag data) {
        var session = TrainEditing.assignmentSession(caller, station);
        if (data.getUUID(SESSION).equals(session)) return true;
        reset(caller, stack);
        return false;
    }

    private static void reset(ServerPlayer caller, ItemStack stack) {
        CustomData.update(DataComponents.CUSTOM_DATA, stack, TrainExpansionToolItem::clearBinding);
        caller.displayClientMessage(label("expansion_carriage"), true);
    }

    private static void clearBinding(CompoundTag tag) {
        clearSelection(tag);
        tag.remove(SESSION);
        tag.remove(STATION);
        tag.remove(DIMENSION);
    }

    private static void handleExpansion(ServerPlayer player, TrainEditorEntity station, ItemStack stack,
                                        CompoundTag data, BlockPos pos) {
        var level = player.serverLevel();
        if (data.contains(PREVIEW, Tag.TAG_LONG_ARRAY)) {
            long[] preview = data.getLongArray(PREVIEW);
            long[] excluded = data.getLongArray(EXCLUDED);
            if (player.isShiftKeyDown() && Arrays.stream(preview).anyMatch(value -> value == pos.asLong())) {
                var selection = new LinkedHashSet<Long>();
                for (long value : excluded) selection.add(value);
                if (!selection.remove(pos.asLong())) selection.add(pos.asLong());
                CustomData.update(DataComponents.CUSTOM_DATA, stack,
                    tag -> tag.putLongArray(EXCLUDED, selection.stream().mapToLong(Long::longValue).toArray()));
                player.displayClientMessage(label("expansion_preview", data.getInt(CARRIAGE) + 1,
                    preview.length - selection.size()), true);
            } else {
                player.displayClientMessage(label("expansion_preview", data.getInt(CARRIAGE) + 1,
                    preview.length - excluded.length), true);
            }
        } else if (!data.contains(FIRST, Tag.TAG_LONG)) {
            CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> tag.putLong(FIRST, pos.asLong()));
            player.displayClientMessage(label("expansion_second", pos.toShortString()), true);
        } else {
            long[] preview = TrainEditing.previewExpansion(level, player, station, BlockPos.of(data.getLong(FIRST)), pos);
            if (preview == null) return;
            if (preview.length == 0) {
                player.displayClientMessage(label("expansion_empty"), true);
                return;
            }
            CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> {
                tag.putLong(SECOND, pos.asLong());
                tag.putLongArray(PREVIEW, preview);
            });
            player.displayClientMessage(label("expansion_preview", data.getInt(CARRIAGE) + 1, preview.length), true);
        }
    }

    private static void clearSelection(CompoundTag tag) {
        tag.remove(CARRIAGE);
        tag.remove(FIRST);
        tag.remove(SECOND);
        tag.remove(PREVIEW);
        tag.remove(EXCLUDED);
    }

    public record ExpansionOutline(BlockPos first, BlockPos second, long[] blocks, long[] excluded,
                                   BlockPos confirmationStation) {}

    public static ExpansionOutline expansionOutline(ItemStack stack, String dimension) {
        var data = data(stack);
        if (!data.hasUUID(SESSION) || !data.getString(DIMENSION).equals(dimension)
            || !data.contains(FIRST, Tag.TAG_LONG)) return null;
        BlockPos confirmationStation = data.contains(PREVIEW, Tag.TAG_LONG_ARRAY)
            ? BlockPos.of(data.getLong(STATION)) : null;
        return new ExpansionOutline(BlockPos.of(data.getLong(FIRST)),
            data.contains(SECOND, Tag.TAG_LONG) ? BlockPos.of(data.getLong(SECOND)) : null,
            data.getLongArray(PREVIEW), data.getLongArray(EXCLUDED), confirmationStation);
    }

    public record PendingExpansion(ItemStack tool, CompoundTag selection) {
        public int carriage() {
            return selection.getInt(CARRIAGE);
        }

        public long first() {
            return selection.getLong(FIRST);
        }

        public long second() {
            return selection.getLong(SECOND);
        }

        public int count() {
            return selection.getLongArray(PREVIEW).length - selection.getLongArray(EXCLUDED).length;
        }

        public TrainEditing.Result apply(ServerPlayer player, TrainEditorEntity station, boolean clear) {
            if (!clear) {
                var result = TrainEditing.confirmExpansion(player.serverLevel(), player, station, carriage(),
                    BlockPos.of(selection.getLong(FIRST)), BlockPos.of(selection.getLong(SECOND)),
                    selection.getLongArray(PREVIEW), selection.getLongArray(EXCLUDED));
                if (result.failed()) return result;
                CustomData.update(DataComponents.CUSTOM_DATA, tool, TrainExpansionToolItem::clearBinding);
                return result;
            }
            CustomData.update(DataComponents.CUSTOM_DATA, tool, TrainExpansionToolItem::clearBinding);
            return new TrainEditing.Result(label("gui.selection_cleared"), false, null);
        }
    }

    public static PendingExpansion pending(ServerPlayer player, TrainEditorEntity station) {
        var session = station.session();
        if (session == null || !session.hasUUID("BlockOwnership")
            || (!player.hasPermissions(2) && !player.getUUID().equals(session.getUUID("Editor")))) return null;
        for (InteractionHand hand : InteractionHand.values()) {
            ItemStack tool = player.getItemInHand(hand);
            if (!(tool.getItem() instanceof TrainExpansionToolItem)) continue;
            var tag = data(tool);
            //noinspection resource
            if (tag.hasUUID(SESSION) && tag.getUUID(SESSION).equals(session.getUUID("BlockOwnership"))
                && tag.getString(DIMENSION).equals(player.level().dimension().location().toString())
                && tag.getLong(STATION) == station.getBlockPos().asLong() && tag.contains(PREVIEW, Tag.TAG_LONG_ARRAY)) {
                return new PendingExpansion(tool, tag);
            }
        }
        return null;
    }

    private static CompoundTag data(ItemStack stack) {
        return stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
    }

    private static Component label(String key, Object... args) {
        return Component.translatable("skyrail_on_call.train_editor." + key, args);
    }
}
