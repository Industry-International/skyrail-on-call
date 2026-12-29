package com.xkmxz.skyrail_on_call.server.menu;

import com.simibubi.create.Create;
import com.simibubi.create.content.trains.entity.Train;
import com.xkmxz.skyrail_on_call.block.entity.CallSignEntity;
import com.xkmxz.skyrail_on_call.server.callsign.CallStopNames;
import com.xkmxz.skyrail_on_call.server.callsign.NavigationStations;
import com.xkmxz.skyrail_on_call.server.train.journey.NavigationTrips;
import com.xkmxz.skyrail_on_call.server.train.journey.StationStops;
import com.xkmxz.skyrail_on_call.server.train.lifecycle.TemporaryTrains;
import com.xkmxz.skyrail_on_call.train.template.TrainTemplates;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;

public final class NavigationMenu extends AbstractContainerMenu {
    public enum Mode { SIGN, PERSONAL, ADMIN, ONBOARD }
    public enum Action { CALL, PREVIEW_STATION, PREVIEW_COORDINATES, START, CANCEL, RENAME, BACK }

    public final Mode mode;
    private final GlobalPos origin;
    private final UUID trainId;
    private final ServerPlayer viewer;
    private GlobalPos target;
    private boolean exact;
    private int coordinateRevision;
    private GlobalPos selectedStation;
    private TemporaryTrains.NavigationCall callPlan;
    private NavigationTrips.Plan preview;
    private Component feedback;
    private NavigationTrips.Trip displayedTrip;
    private CompoundTag snapshot = new CompoundTag();
    private long lastUpdate = Long.MIN_VALUE;

    public static boolean open(ServerPlayer player, Mode mode, GlobalPos origin, Train train) {
        return player.openMenu(new SimpleMenuProvider((id, inventory, who) ->
            new NavigationMenu(id, mode, origin, train == null ? null : train.id, player),
            NavigationTrips.text("title")), buffer -> buffer.writeEnum(mode)).isPresent();
    }

    public NavigationMenu(int id, Inventory inventory, RegistryFriendlyByteBuf buffer) {
        this(id, buffer.readEnum(Mode.class), null, null, null);
    }

    private NavigationMenu(int id, Mode mode, GlobalPos origin, UUID trainId, ServerPlayer viewer) {
        super(ClaimMenuTypes.NAVIGATION.get(), id);
        this.mode = mode;
        this.origin = origin;
        this.trainId = trainId;
        this.viewer = viewer;
    }

    public boolean coordinatesAllowed() { return mode == Mode.PERSONAL || mode == Mode.ADMIN; }
    public CompoundTag snapshot() { return snapshot; }
    void receive(CompoundTag data) { snapshot = data; }

    @Override
    public boolean stillValid(Player player) {
        if (!(player instanceof ServerPlayer server)) return true;
        if (mode == Mode.SIGN) return origin != null && origin.dimension().equals(server.serverLevel().dimension())
            && server.canInteractWithBlock(origin.pos(), 0) && origin.pos().closerToCenterThan(server.getEyePosition(), 6)
            && server.serverLevel().getBlockEntity(origin.pos()) instanceof CallSignEntity;
        Train train = Create.RAILWAYS.trains.get(trainId);
        if (train == null || train.invalid) return false;
        UUID owner = TemporaryTrains.data(train).skyrail$claimant();
        return switch (mode) {
            case ADMIN -> owner != null && server.hasPermissions(2);
            case PERSONAL -> server.getUUID().equals(owner);
            case ONBOARD -> StationStops.canConfigure(server, train);
            case SIGN -> false;
        };
    }

    @Override
    public ItemStack quickMoveStack(Player player, int slot) { return ItemStack.EMPTY; }

    void act(ServerPlayer player, NavigationPayload.Request request) {
        if (!stillValid(player)) return;
        var stations = NavigationStations.get(player);
        var source = origin == null ? null : stations.get(player, origin);
        var train = mode == Mode.SIGN ? null : Create.RAILWAYS.trains.get(trainId);
        var trip = NavigationTrips.get(player, origin, trainId);
        if (trip != null && trip.active() && request.action() != Action.CANCEL && request.action() != Action.BACK) return;
        switch (request.action()) {
            case CALL -> {
                if (mode != Mode.SIGN) return;
                displayedTrip = null;
                var sign = (CallSignEntity) player.serverLevel().getBlockEntity(origin.pos());
                feedback = call(player, sign.track());
            }
            case PREVIEW_STATION, PREVIEW_COORDINATES -> {
                displayedTrip = null;
                exact = request.action() == Action.PREVIEW_STATION;
                preview = null;
                target = null;
                selectedStation = null;
                callPlan = null;
                if (exact) {
                    var key = NavigationStations.position(request.data());
                    var station = key == null ? null : stations.get(player, key);
                    if (station != null && !key.equals(origin)) {
                        target = GlobalPos.of(key.dimension(), station.track());
                        selectedStation = key;
                    }
                } else if (coordinatesAllowed() && request.data().contains("Pos", 4)) {
                    coordinateRevision = request.data().getInt("Revision");
                    var pos = BlockPos.of(request.data().getLong("Pos"));
                    if (player.serverLevel().getWorldBorder().isWithinBounds(pos)
                        && !player.serverLevel().isOutsideBuildHeight(pos)) {
                        target = GlobalPos.of(player.serverLevel().dimension(), pos);
                    }
                }
                preview = target == null ? null : plan(player, source, train);
                feedback = NavigationTrips.text(preview == null ? "no_route" : "reachable");
            }
            case START -> {
                boolean confirmed = exact
                    ? selectedStation != null && selectedStation.equals(NavigationStations.position(request.data()))
                    : target != null && request.data().contains("Pos", 4) && target.pos().asLong() == request.data().getLong("Pos")
                        && coordinateRevision == request.data().getInt("Revision");
                if (!confirmed || target == null || preview == null || NavigationTrips.busy(player, trainId)) {
                    feedback = NavigationTrips.text("busy");
                    break;
                }
                var station = exact ? stations.get(player, selectedStation) : null;
                if (exact && (station == null || !station.track().equals(target.pos()))) {
                    preview = null;
                    feedback = NavigationTrips.text("no_route");
                    break;
                }
                if (mode != Mode.SIGN) preview = plan(player, source, train);
                if (preview == null || mode == Mode.SIGN && (source == null || callPlan == null)) {
                    feedback = NavigationTrips.text("no_route");
                    break;
                }
                var name = station == null ? Component.literal(target.pos().toShortString()) : station.name(player);
                if (mode == Mode.SIGN) {
                    String result = TemporaryTrains.callNavigation(player, origin, source.track(), callPlan);
                    feedback = Component.translatable("skyrail_on_call." + result);
                    if ("preparing_call".equals(result)) {
                        NavigationTrips.waitForTrain(player, origin, target, selectedStation, name, preview);
                    }
                } else {
                    feedback = NavigationTrips.text(Math.abs(preview.path().distance) <= 0.05 ? "already_there"
                        : NavigationTrips.start(player, train, target, selectedStation, name, preview) ? "travel" : "busy");
                }
            }
            case CANCEL -> {
                NavigationTrips.cancel(player, trip);
                feedback = null;
                target = null;
                preview = null;
            }
            case RENAME -> {
                String name = request.data().getString("Name").strip();
                if (source != null && canRename(player, source) && TrainTemplates.validStationName(name)) {
                    CallStopNames.rename(player.serverLevel(), source.track(), name);
                    feedback = NavigationTrips.text("renamed");
                }
            }
            case BACK -> {
                if (coordinatesAllowed()) ClaimMenu.open(player, mode == Mode.ADMIN, "");
                else if (mode == Mode.ONBOARD) TrainSettingsMenu.open(player, train);
                return;
            }
        }
        sync(player);
    }

    private Component call(ServerPlayer player, BlockPos track) {
        return Component.translatable("skyrail_on_call."
            + TemporaryTrains.call(player.serverLevel(), player, origin.pos(), track));
    }

    private NavigationTrips.Plan plan(ServerPlayer player, NavigationStations.Station source, Train train) {
        if (mode == Mode.SIGN) {
            callPlan = source == null || !origin.dimension().equals(target.dimension()) || source.track().equals(target.pos())
                ? null : TemporaryTrains.previewNavigation(player, source.track(), target);
            return callPlan == null ? null : callPlan.plan();
        }
        return NavigationTrips.plan(player.getServer(), train, target, exact);
    }

    private static boolean canRename(ServerPlayer player, NavigationStations.Station source) {
        return player.hasPermissions(2) || player.getUUID().equals(source.owner());
    }

    @Override
    public void broadcastChanges() {
        super.broadcastChanges();
        if (viewer == null) return;
        long now = viewer.getServer().overworld().getGameTime();
        if (lastUpdate == Long.MIN_VALUE || now - lastUpdate >= 10) {
            lastUpdate = now;
            sync(viewer);
        }
    }

    private void sync(ServerPlayer player) {
        var next = new CompoundTag();
        var data = NavigationStations.get(player);
        var source = origin == null ? null : data.get(player, origin);
        var trip = NavigationTrips.get(player, origin, trainId);
        var train = Create.RAILWAYS.trains.get(trip != null ? trip.train : trainId);
        var dimension = player.serverLevel().dimension();
        if (train != null && !train.carriages.isEmpty() && train.graph != null) {
            var point = train.carriages.getFirst().getLeadingPoint();
            if (point.node1 != null) dimension = point.node1.getLocation().getDimension();
        }
        next.putString("Dimension", dimension.location().toString());
        if (origin != null) next.put("Origin", NavigationStations.position(origin));
        if (source != null) {
            next.putLong("Center", source.track().asLong());
            next.putString("Source", encode(source.name(player), player));
            next.putBoolean("Rename", canRename(player, source));
        }
        if (train != null) {
            next.putString("Train", encode(train.name, player));
            var level = player.getServer().getLevel(dimension);
            var pos = level == null || train.carriages.isEmpty() ? null
                : TemporaryTrains.position(train, train.carriages.getFirst(), level);
            if (pos != null) {
                next.putLong("Vehicle", BlockPos.containing(pos).asLong());
                if (source == null) next.putLong("Center", BlockPos.containing(pos).asLong());
            }
        }
        var list = new ListTag();
        for (var pos : data.discovered(player)) {
            var station = data.get(player, pos);
            if (station == null || list.size() >= 2048) continue;
            var tag = NavigationStations.position(pos);
            tag.putLong("Track", station.track().asLong());
            tag.putString("Name", encode(station.name(player), player));
            var level = player.getServer().getLevel(pos.dimension());
            tag.putBoolean("Available", !pos.equals(origin) && dimension.equals(pos.dimension())
                && level != null && (!level.hasChunkAt(station.track()) || TemporaryTrains.isCallStop(level, station.track())));
            list.add(tag);
        }
        next.put("Stations", list);
        if (feedback != null) next.putString("Feedback", encode(feedback, player));
        boolean showTrip = trip != null && (trip.active() || trip == displayedTrip || target == null && feedback == null && displayedTrip == null);
        if (target != null && !showTrip) {
            next.putLong("Target", target.pos().asLong());
            if (exact) next.put("Selected", NavigationStations.position(selectedStation));
            else next.putInt("Revision", coordinateRevision);
        }
        if (showTrip) {
            displayedTrip = trip;
            next.putString("Phase", trip.phase);
            if (trip.failure != null) next.putString("Failure", encode(trip.failure, player));
            if (trip.destinationSign != null) next.put("Selected", NavigationStations.position(trip.destinationSign));
            next.putBoolean("Active", trip.active());
            next.putString("Destination", encode(trip.name, player));
            next.putLong("Target", trip.target.pos().asLong());
            if (trip.phase.equals("travel") && train != null) {
                next.putDouble("Remaining", Math.abs(train.navigation.distanceToDestination));
            }
        }
        var plan = showTrip ? trip.plan : preview;
        if (plan != null) {
            next.putBoolean("Ready", !showTrip);
            next.putLong("Parking", BlockPos.containing(plan.end()).asLong());
            next.putDouble("Distance", Math.abs(plan.path().distance));
            next.putLongArray("RouteCurves", !showTrip && callPlan != null ? callPlan.previewGeometry() : plan.geometry());
        }
        if (!next.equals(snapshot)) {
            snapshot = next;
            PacketDistributor.sendToPlayer(player, new NavigationPayload.State(containerId, next));
        }
    }

    private static String encode(Component text, ServerPlayer player) {
        return Component.Serializer.toJson(text, player.registryAccess());
    }
}
