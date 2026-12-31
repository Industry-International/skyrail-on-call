package com.xkmxz.skyrail_on_call.server.callsign;

import static com.xkmxz.skyrail_on_call.server.train.lifecycle.LoadedChunks.hasLoadedChunk;

import com.simibubi.create.AllBlocks;
import com.simibubi.create.content.trains.station.StationBlockEntity;
import com.xkmxz.skyrail_on_call.block.CallSigns;
import com.xkmxz.skyrail_on_call.block.entity.CallSignEntity;
import com.xkmxz.skyrail_on_call.server.menu.BindingMenu;
import com.xkmxz.skyrail_on_call.server.train.journey.NavigationTrips;
import com.xkmxz.skyrail_on_call.server.train.lifecycle.TemporaryTrains;
import com.xkmxz.skyrail_on_call.server.train.lifecycle.TrainPlacement;
import java.lang.ref.WeakReference;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

public final class BindingActions {
    private record Pending(WeakReference<BlockEntity> first, long expires) {}
    private record Placement(Pending selection, WeakReference<BlockEntity> placed, long deadline) {}
    private static final Map<ServerPlayer, Pending> PENDING = new WeakHashMap<>();
    private static final Map<ServerPlayer, Placement> PLACEMENTS = new WeakHashMap<>();

    private BindingActions() {}

    @SuppressWarnings("resource")
    private static BlockEntity firstEndpoint(ServerPlayer player) {
        var pending = PENDING.get(player);
        if (pending == null || pending.expires <= player.serverLevel().getGameTime()) return null;
        var first = pending.first.get();
        return first != null && first.getLevel() == player.serverLevel() && !first.isRemoved() ? first : null;
    }

    private static boolean selectingStation(Player player) {
        if (player instanceof ServerPlayer server) return firstEndpoint(server) instanceof CallSignEntity;
        var preview = BindingSelection.preview(player);
        return preview != null && preview.sign();
    }

    // 在 Create 的站台物品处理潜行清除选轨之前，消费绑定操作。
    public static void useStationOnBlock(PlayerInteractEvent.RightClickBlock event) {
        if (!event.getItemStack().is(AllBlocks.TRACK_STATION.asItem())) return;
        var player = event.getEntity();
        var level = event.getLevel();
        if (player.isSpectator() || !hasLoadedChunk(level, event.getPos())) return;
        var endpoint = level.getBlockEntity(event.getPos());
        if (!(endpoint instanceof CallSignEntity)
            && !(endpoint instanceof StationBlockEntity && selectingStation(player))) return;
        event.setCancellationResult(InteractionResult.sidedSuccess(level.isClientSide));
        event.setCanceled(true);
        if (player instanceof ServerPlayer server) click(server, endpoint);
    }

    public static void useStationInAir(PlayerInteractEvent.RightClickItem event) {
        var player = event.getEntity();
        if (!event.getItemStack().is(AllBlocks.TRACK_STATION.asItem())
            || !player.isShiftKeyDown() || !selectingStation(player)) return;
        event.setCancellationResult(InteractionResult.sidedSuccess(event.getLevel().isClientSide));
        event.setCanceled(true);
        if (player instanceof ServerPlayer server) cancel(server);
    }

    public static void endpointPlaced(BlockEvent.EntityPlaceEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || !PENDING.containsKey(player)) return;
        var first = firstEndpoint(player);
        var state = event.getPlacedBlock();
        boolean placingSign = first instanceof StationBlockEntity && state.is(CallSigns.CALL_SIGN.get());
        boolean placingStation = first instanceof CallSignEntity && AllBlocks.TRACK_STATION.has(state);
        if (!placingSign && !placingStation) return;
        var level = player.serverLevel();
        if (event.getLevel() != level || !hasLoadedChunk(level, event.getPos())) return;
        var placed = level.getBlockEntity(event.getPos());
        if (placed == null) return;
        PLACEMENTS.putIfAbsent(player, new Placement(PENDING.get(player), new WeakReference<>(placed),
            level.getGameTime() + 100));
    }

    // Create 在方块实体 tick 时才建立轨道站点。只跟踪本次放置的实体，避免绑定到同位置的替换方块。
    public static void finishPlacements(@SuppressWarnings("unused") ServerTickEvent.Post event) {
        if (PLACEMENTS.isEmpty()) return;
        PLACEMENTS.entrySet().removeIf(entry -> {
            var player = entry.getKey();
            var placement = entry.getValue();
            var placed = placement.placed.get();
            var first = firstEndpoint(player);
            var level = player.serverLevel();
            if (player.isRemoved() || !player.isAlive() || PENDING.get(player) != placement.selection
                || first == null || placed == null || placed.isRemoved() || placed.getLevel() != level
                || !hasLoadedChunk(level, placed.getBlockPos())
                || level.getBlockEntity(placed.getBlockPos()) != placed) return true;
            if (first instanceof StationBlockEntity station && placed instanceof CallSignEntity sign) {
                complete(player, sign, station);
            } else if (first instanceof CallSignEntity sign && placed instanceof StationBlockEntity station) {
                if (station.getStation() == null && level.getGameTime() < placement.deadline) return false;
                complete(player, sign, station);
            }
            return true;
        });
    }

    public static Component text(String key, Object... args) {
        return Component.translatable("skyrail_on_call.binding." + key, args);
    }

    public static void cancel(ServerPlayer player) {
        PLACEMENTS.remove(player);
        var pending = PENDING.remove(player);
        if (pending == null) return;
        PacketDistributor.sendToPlayer(player, new BindingSelection(BlockPos.ZERO, false, 0));
        //noinspection resource
        if (pending.expires > player.serverLevel().getGameTime()) player.displayClientMessage(text("cancelled"), true);
    }

    public static void click(ServerPlayer player, BlockEntity clicked) {
        var level = player.serverLevel();
        var pos = clicked.getBlockPos();
        if (player.isSpectator() || !player.canInteractWithBlock(pos, 0) || player.containerMenu != player.inventoryMenu) return;
        var bindings = StationBindings.get(level);
        var link = bindings.at(pos);
        var first = firstEndpoint(player);
        if (first == null) {
            if (link != null) {
                cancel(player);
                BindingMenu.open(player, pos, link);
                return;
            }
            if (!editable(player, clicked)) {
                player.displayClientMessage(text("denied"), true);
                return;
            }
            long expires = level.getGameTime() + 1200;
            PENDING.put(player, new Pending(new WeakReference<>(clicked), expires));
            PacketDistributor.sendToPlayer(player, new BindingSelection(pos, clicked instanceof CallSignEntity, expires));
            return;
        }
        if (link != null || bindings.at(first.getBlockPos()) != null) {
            player.displayClientMessage(text("taken"), true);
            return;
        }
        if (first instanceof CallSignEntity sign && clicked instanceof StationBlockEntity station) {
            complete(player, sign, station);
        } else if (first instanceof StationBlockEntity station && clicked instanceof CallSignEntity sign) {
            complete(player, sign, station);
        } else {
            player.displayClientMessage(text("opposite"), true);
        }
    }

    private static void complete(ServerPlayer player, CallSignEntity sign, StationBlockEntity station) {
        String result = bind(player, sign, station);
        if (result.equals("success")) {
            PENDING.remove(player);
            PacketDistributor.sendToPlayer(player, new BindingSelection(BlockPos.ZERO, false, 0));
        }
        player.displayClientMessage(text(result), true);
    }

    @SuppressWarnings("BooleanMethodIsAlwaysInverted")
    private static boolean editable(ServerPlayer player, BlockEntity endpoint) {
        var level = player.serverLevel();
        var pos = endpoint.getBlockPos();
        return !player.isSpectator() && player.mayBuild() && hasLoadedChunk(level, pos)
            && level.mayInteract(player, pos) && level.getBlockEntity(pos) == endpoint
            && (!(endpoint instanceof CallSignEntity sign) || NavigationStations.get(player).canManage(player, sign));
    }

    private static boolean busy(ServerLevel level, BlockPos sign) {
        return TemporaryTrains.hasTrain(level, sign) || NavigationTrips.usesSign(GlobalPos.of(level.dimension(), sign));
    }

    private static String bind(ServerPlayer player, CallSignEntity sign, StationBlockEntity station) {
        var level = player.serverLevel();
        var pos = sign.getBlockPos();
        int limit = CallSignActions.MAX_BIND_DISTANCE;
        if (pos.distSqr(station.getBlockPos()) > limit * limit) return "range";
        if (!editable(player, sign) || !editable(player, station)) return "denied";
        if (busy(level, pos)) return "busy";
        var track = station.edgePoint.getGlobalPosition();
        if (!hasLoadedChunk(level, track) || !station.edgePoint.hasValidTrack()) return "invalid";
        var target = station.getStation();
        if (target == null || target.assembling || target.edgeLocation == null) return "invalid";
        var link = new StationBindings.Link(pos, station.getBlockPos(), target.id, track, sign.originalTrack());
        var bindings = StationBindings.get(level);
        var graph = bindings.graph(link);
        if (graph == null || TrainPlacement.platformAnchor(graph, target) == null) return "invalid";
        if (!bindings.bind(level, sign, link)) return "taken";
        sign.claimName(player.getUUID());
        return "success";
    }

    public static String unlink(ServerPlayer player, StationBindings.Link link) {
        var level = player.serverLevel();
        var bindings = StationBindings.get(level);
        if (bindings.at(link.sign()) != link || !hasLoadedChunk(level, link.sign())
            || !hasLoadedChunk(level, link.platform())
            || !(level.getBlockEntity(link.sign()) instanceof CallSignEntity sign)
            || !(level.getBlockEntity(link.platform()) instanceof StationBlockEntity platform)) return "invalid";
        if (!editable(player, sign) || !editable(player, platform)) return "denied";
        if (busy(level, link.sign())) return "busy";
        bindings.remove(level, link.platform());
        return "removed";
    }
}
