package com.xkmxz.skyrail_on_call.server.callsign;

import com.xkmxz.skyrail_on_call.block.entity.CallSignEntity;
import com.xkmxz.skyrail_on_call.item.CallSignItem;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainRuntime;
import com.xkmxz.skyrail_on_call.server.menu.NavigationMenu;
import com.xkmxz.skyrail_on_call.server.train.lifecycle.TemporaryTrains;
import com.xkmxz.skyrail_on_call.server.train.navigation.NavigationTrips;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainStatus;
import com.xkmxz.skyrail_on_call.train.template.StationNameGroup.StationName;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;

public final class CallSignActions {
    public static final int MAX_BIND_DISTANCE = 16;

    public static void initializePlacement(ServerLevel level, CallSignEntity sign, @Nullable Player placer) {
        // BlockItem applies the manual track selection before the block's setPlacedBy callback.
        if (sign.track() != null) {
            CallStopNames.assignedName(level, sign.track());
            return;
        }
        if (placer != null) sign.claimName(placer.getUUID());
        BlockPos track = TemporaryTrains.nearestCallStop(level, sign.getBlockPos());
        if (track != null) {
            bindSelection(sign, placer, track);
            CallStopNames.assignedName(level, track, sign.localName());
            return;
        }
        if (sign.localName() == null) {
            var name = CallStopNames.randomName();
            if (name != null) sign.setLocalName(name);
        }
    }

    public static boolean canRenameUnbound(ServerPlayer player, CallSignEntity sign) {
        return sign.track() == null && (sign.nameOwner() == null || player.hasPermissions(2)
            || player.getUUID().equals(sign.nameOwner()));
    }

    public static void rename(ServerLevel level, CallSignEntity sign, String name, @Nullable Player editor) {
        var bindings = StationBindings.get(level);
        var link = bindings.at(sign.getBlockPos());
        if (link != null) {
            bindings.rename(level, link, name);
            return;
        }
        if (sign.track() != null) {
            CallStopNames.rename(level, sign.track(), name);
        }
        if (sign.originalTrack() == null) {
            if (editor != null) sign.claimName(editor.getUUID());
            sign.setLocalName(StationName.legacy(name));
        }
    }

    public static void open(ServerLevel level, ServerPlayer player, BlockPos pos) {
        long started = System.nanoTime();
        if (!player.canInteractWithBlock(pos, 0) || !pos.closerToCenterThan(player.getEyePosition(), 6)
            || !(level.getBlockEntity(pos) instanceof CallSignEntity sign)) return;
        var stations = NavigationStations.get(player);
        var key = GlobalPos.of(level.dimension(), pos);
        if (sign.track() != null && stations.get(player, key) == null) {
            if (StationBindings.get(level).at(pos) == null && !TemporaryTrains.isCallStop(level, sign.track())) {
                player.displayClientMessage(Component.translatable("skyrail_on_call.invalid_track"), true);
                return;
            }
            var station = stations.discover(player, sign);
            if (station != null) player.displayClientMessage(NavigationTrips.text("discovered", station.name(player)), true);
        }
        boolean opened = NavigationMenu.open(player, NavigationMenu.Mode.SIGN, key, null);
        TrainRuntime.debug().record("叫车牌菜单", "player=" + player.getUUID() + " sign=" + key
            + " opened=" + opened + " menu=" + player.containerMenu.containerId
            + " elapsedUs=" + (System.nanoTime() - started) / 1000);
    }

    public static void call(ServerLevel server, ServerPlayer caller, BlockPos pos) {
        String result = "too_far";
        if (caller.canInteractWithBlock(pos, 0) && pos.closerToCenterThan(caller.getEyePosition(), 6)) {
            result = server.getBlockEntity(pos) instanceof CallSignEntity sign
                ? call(caller, sign) : "unbound";
        }
        caller.displayClientMessage(Component.translatable("skyrail_on_call." + result), true);
    }

    public static String call(ServerPlayer caller, CallSignEntity sign) {
        var level = caller.serverLevel();
        var result = TemporaryTrains.call(level, caller, sign.getBlockPos(), sign.track());
        BlockPos selected = result.automaticTrack();
        if (selected != null) {
            sign.bind(selected);
            CallStopNames.assignedName(level, selected, sign.localName());
            NavigationStations.get(caller).discover(caller, sign);
        }
        return result.status();
    }

    public static boolean selectTrack(ServerLevel level, Player player, ItemStack stack, BlockPos track) {
        if (!player.canInteractWithBlock(track, 0)) {
            return false;
        }
        CompoundTag target = new CompoundTag();
        target.putString("Dimension", level.dimension().location().toString());
        target.putLong("Track", track.asLong());
        CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> tag.put(CallSignItem.SELECTION, target));
        player.displayClientMessage(Component.translatable("skyrail_on_call.track_selected", track.toShortString()), true);
        return true;
    }

    public static String validatePlacement(ServerLevel level, BlockPos sign, CompoundTag target) {
        BlockPos track = BlockPos.of(target.getLong("Track"));
        int limit = MAX_BIND_DISTANCE;
        if (!target.getString("Dimension").equals(level.dimension().location().toString())
            || sign.distSqr(track) > limit * limit) {
            return "selection_out_of_range";
        }
        if (TrainStatus.hasCall(GlobalPos.of(level.dimension(), sign))) {
            return "already_called";
        }
        if (!TemporaryTrains.isCallStop(level, track)) {
            return "invalid_track";
        }
        return null;
    }

    public static void bindSelection(CallSignEntity sign, @Nullable Player player, BlockPos track) {
        sign.bind(track);
        if (player != null) {
            player.displayClientMessage(Component.translatable("skyrail_on_call.bound", track.toShortString()), true);
        }
    }

    private CallSignActions() {}
}
