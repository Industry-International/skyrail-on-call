package com.xkmxz.skyrail_on_call.server.menu;

import com.xkmxz.skyrail_on_call.network.NetworkSession;
import com.xkmxz.skyrail_on_call.server.network.SnapshotPolicy;
import com.xkmxz.skyrail_on_call.server.network.NetworkDiagnostics.Metric;
import com.xkmxz.skyrail_on_call.server.network.NetworkGateway;
import static com.xkmxz.skyrail_on_call.server.train.lifecycle.LoadedChunks.hasLoadedChunk;

import com.simibubi.create.Create;
import com.simibubi.create.content.trains.entity.Train;
import com.simibubi.create.content.trains.entity.TravellingPoint;
import com.xkmxz.skyrail_on_call.block.entity.CallSignEntity;
import com.xkmxz.skyrail_on_call.config.Config.Performance;
import com.xkmxz.skyrail_on_call.config.Config;
import com.xkmxz.skyrail_on_call.server.callsign.CallSignActions;
import com.xkmxz.skyrail_on_call.server.callsign.NavigationStations;
import com.xkmxz.skyrail_on_call.server.callsign.StationBindings;
import com.xkmxz.skyrail_on_call.server.train.journey.StationStops;
import com.xkmxz.skyrail_on_call.server.train.lifecycle.SignTrainRemoval;
import com.xkmxz.skyrail_on_call.server.train.lifecycle.TemporaryTrains;
import com.xkmxz.skyrail_on_call.server.train.navigation.NavigationTrips;
import com.xkmxz.skyrail_on_call.server.train.navigation.PreviewCache;
import com.xkmxz.skyrail_on_call.server.train.navigation.Trip;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainActivity;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainIdentity;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainRuntime;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainStatus;
import com.xkmxz.skyrail_on_call.train.template.TrainTemplates;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import javax.annotation.Nonnull;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.LongArrayTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

public final class NavigationMenu extends AbstractContainerMenu {
    public enum Mode { SIGN, PERSONAL, ADMIN, ONBOARD }
    public enum Action { CALL, PREVIEW_STATION, PREVIEW_COORDINATES, START, CANCEL, RENAME, BACK, PICKUP, SOURCE, CYCLE_TRAIN, CLEAR_DESTINATION, FILTER_TRAINS, TRAIN_PAGE, SELECT_TRAIN, APPLY_MAP, VIEW_TRIP, CLOSE_TRIP, CHECK_MAP, DELETE_NEAREST, CONFIRM_DELETE, CANCEL_DELETE }
    private enum Source { CLAIMED, EXISTING, NEW }

    public final Mode mode;
    private final boolean opensJourney;
    private final Trip remoteJourney;
    private final String returnSearch;
    private final int returnPage;
    private final GlobalPos origin;
    private UUID trainId;
    private Train observedTrain;
    private Source trainSource = Source.CLAIMED;
    private NavigationStations.Station pickup;
    private int previewVersion;
    private int mapRequest;
    private boolean pendingApply;
    private boolean mapAccepted;
    private int trainPage;
    private String trainQuery = "";
    private final ServerPlayer viewer;
    private GlobalPos target;
    private boolean exact;
    private int coordinateRevision;
    private GlobalPos selectedStation;
    private TemporaryTrains.NavigationCall callPlan;
    private NavigationTrips.Plan preview;
    private final PreviewCache previewCache = new PreviewCache();

    public int previewCacheSize() {
        return previewCache.size();
    }
    private Component feedback;
    private String deleteResult;
    private SignTrainRemoval deletion;
    private boolean previewSuccess;
    private Trip displayedTrip;
    private Trip inspectedTrip;
    private CompoundTag mapCheck;
    private boolean focusTrain = true;
    private Trip pendingSpawn;
    private CompoundTag snapshot = new CompoundTag();
    private int snapshotRevision = -1;
    private Metric fullReason = Metric.INITIAL;
    private boolean recovering;
    private boolean awaitingSnapshot;
    private record StationRow(NavigationStations.Station station, Component name, boolean available, CompoundTag tag) {}
    private final List<StationRow> stationRows = new ArrayList<>();
    private static final int STATION_VERIFY_TICKS = 40;
    private long stationRevision = -1;
    private long stationCheckedAt;
    private int discoveredCount;
    private ResourceKey<Level> stationDimension;
    private BlockPos sourceTrack;
    private ListTag stationList = new ListTag();
    private long lastUpdate = Long.MIN_VALUE;
    private NetworkSession signSession;
    private long openingToken;
    private long baseToken;
    private boolean initialSync = true;
    private java.util.function.Consumer<String> clientTrace;

    public boolean synchronizing() {
        return initialSync;
    }

    public String traceId() {
        return "menu=" + containerId + " token=" + openingToken + " baseToken=" + baseToken;
    }

    public void tracePackets(java.util.function.Consumer<String> trace) {
        clientTrace = trace;
    }

    public static boolean open(ServerPlayer player, Mode mode, GlobalPos origin, Train train) {
        var session = mode == Mode.SIGN ? TrainRuntime.session(player) : null;
        long base = session == null ? 0 : session.signToken(origin);
        long token = session == null ? 0 : session.nextSignToken();
        var opened = player.openMenu(new SimpleMenuProvider((id, inventory, who) ->
            new NavigationMenu(id, mode, origin, train == null ? null : train.id, player, false, null, "", 0),
            NavigationTrips.text("title")), buffer -> {
                buffer.writeEnum(mode);
                buffer.writeBoolean(false);
                if (session != null) {
                    buffer.writeLong(base);
                    buffer.writeLong(token);
                }
            });
        if (opened.isEmpty()) return false;
        if (session != null && player.containerMenu instanceof NavigationMenu menu && menu.containerId == opened.getAsInt()) {
            menu.baseToken = base;
            menu.openingToken = token;
            menu.restoreSign(session);
            menu.broadcastChanges();
        }
        return true;
    }

    static boolean openRemoteJourney(ServerPlayer player, boolean admin, Trip trip, String search, int page) {
        var mode = admin ? Mode.ADMIN : Mode.PERSONAL;
        return player.openMenu(new SimpleMenuProvider((id, inventory, who) ->
            new NavigationMenu(id, mode, null, trip.train(), player, true, trip, search, page),
            NavigationTrips.text("journey")), buffer -> {
                buffer.writeEnum(mode);
                buffer.writeBoolean(true);
            }).isPresent();
    }

    public NavigationMenu(int id, @SuppressWarnings("unused") Inventory inventory,
                          RegistryFriendlyByteBuf buffer) {
        this(id, buffer.readEnum(Mode.class), null, null, null, buffer.readBoolean(), null, "", 0);
        if (mode == Mode.SIGN && buffer.readableBytes() >= 16) {
            baseToken = buffer.readLong();
            openingToken = buffer.readLong();
        }
    }

    public void restoreSign(NetworkSession session) {
        if (openingToken == 0 || session == null || !initialSync) return;
        signSession = session;
        var base = session.signBase(baseToken);
        if (base != null) {
            snapshot = base;
            snapshotRevision = 0;
        }
    }

    private void rememberOpening() {
        if (initialSync && signSession != null) {
            var key = origin != null ? origin : NavigationStations.position(snapshot.getCompound("Origin"));
            signSession.rememberSign(key, openingToken, snapshot);
        }
        initialSync = false;
    }

    private NavigationMenu(int id, Mode mode, GlobalPos origin, UUID trainId, ServerPlayer viewer,
                           boolean opensJourney, Trip remoteJourney, String returnSearch, int returnPage) {
        super(ClaimMenuTypes.NAVIGATION.get(), id);
        this.mode = mode;
        this.origin = origin;
        this.trainId = trainId;
        if (viewer != null && trainId != null) observedTrain = Create.RAILWAYS.trains.get(trainId);
        this.viewer = viewer;
        this.opensJourney = opensJourney;
        this.remoteJourney = remoteJourney;
        this.returnSearch = returnSearch;
        this.returnPage = returnPage;
    }

    private boolean registry() { return mode == Mode.PERSONAL || mode == Mode.ADMIN; }

    public boolean coordinatesAllowed() { return mode == Mode.PERSONAL || mode == Mode.ADMIN; }
    public boolean opensJourney() { return opensJourney; }
    public CompoundTag snapshot() { return snapshot; }

    void receive(CompoundTag data) {
        if (clientTrace != null) clientTrace.accept("FULL first=" + initialSync + " recovery=" + awaitingSnapshot
            + " stations=" + data.getList("Stations", 10).size());
        snapshot = data;
        rememberOpening();
        snapshotRevision = 0;
        awaitingSnapshot = false;
    }

    NavigationPayload.Failure receivePatch(NavigationPayload.Patch packet) {
        if (awaitingSnapshot) return null;
        if (snapshotRevision >= 0 && packet.base() == snapshotRevision) {
            CompoundTag next = packet.delta().apply(snapshot);
            if (NavigationRoutes.expand(snapshot, next) && NavigationRows.expand(snapshot, next)) {
                if (clientTrace != null) clientTrace.accept("PATCH first=" + initialSync + " base=" + packet.base()
                    + " stationsChanged=" + (next.get("Stations") != snapshot.get("Stations")));
                snapshot = next;
                rememberOpening();
                snapshotRevision++;
                return null;
            }
            awaitingSnapshot = true;
            if (clientTrace != null) clientTrace.accept("RESYNC reason=REFERENCE");
            return NavigationPayload.Failure.REFERENCE;
        }
        awaitingSnapshot = true;
        if (clientTrace != null) clientTrace.accept("RESYNC base=" + packet.base() + " local=" + snapshotRevision);
        return snapshotRevision < 0 ? NavigationPayload.Failure.MISSING : NavigationPayload.Failure.VERSION;
    }

    void requestSnapshot(ServerPlayer player, NavigationPayload.Failure failure) {
        if (recovering) return;
        recovering = true;
        fullReason = switch (failure) {
            case MISSING -> Metric.MISSING;
            case VERSION -> Metric.VERSION;
            case REFERENCE -> Metric.REFERENCE;
        };
        snapshotRevision = -1;
        TrainRuntime.navigationScheduler().cancel(player, this);
        lastUpdate = Long.MIN_VALUE;
    }

    @Override
    public void removed(@Nonnull Player player) {
        if (player instanceof ServerPlayer server) {
            TrainRuntime.navigationScheduler().cancel(server, this);
            cancelPreview(server);
        }
        super.removed(player);
    }

    @Override
    @SuppressWarnings("resource")
    public boolean stillValid(@Nonnull Player player) {
        if (!(player instanceof ServerPlayer server)) return true;
        if (mode == Mode.SIGN) return origin != null && origin.dimension().equals(server.serverLevel().dimension())
            && server.canInteractWithBlock(origin.pos(), 0) && origin.pos().closerToCenterThan(server.getEyePosition(), 6)
            && server.serverLevel().getBlockEntity(origin.pos()) instanceof CallSignEntity;
        if (mode == Mode.ADMIN) return server.hasPermissions(2);
        if (mode == Mode.PERSONAL) return server.isAlive();
        Train train = Create.RAILWAYS.trains.get(trainId);
        return train != null && train == observedTrain && !train.invalid && StationStops.canConfigure(server, train);
    }

    @Override
    @Nonnull
    public ItemStack quickMoveStack(@Nonnull Player player, int slot) { return ItemStack.EMPTY; }

    @SuppressWarnings("resource")
    void act(ServerPlayer player, NavigationPayload.Request request) {
        if (!stillValid(player)) return;
        if (request.action() == Action.APPLY_MAP && registry()) {
            mapRequest = request.data().getInt("Request");
            mapAccepted = false;
            pendingApply = false;
        }
        if (discardReplacedTrain()) {
            sync(player);
            return;
        }
        if (opensJourney && request.action() != Action.CANCEL && request.action() != Action.BACK) return;
        var stations = NavigationStations.get(player);
        var source = origin == null ? null : stations.get(player, origin);
        var train = mode == Mode.SIGN || trainSource == Source.NEW ? null : Create.RAILWAYS.trains.get(trainId);
        var inspecting = inspectedTrip;
        var trip = trip(player);
        if (request.action() == Action.CANCEL && inspecting != inspectedTrip) return;
        boolean browsing = switch (request.action()) {
            case FILTER_TRAINS, TRAIN_PAGE, SOURCE, VIEW_TRIP, CLOSE_TRIP -> registry();
            case BACK, CANCEL -> true;
            default -> false;
        };
        if (!browsing && (inspectedTrip != null || trip != null && trip.active())) {
            if (request.action() == Action.APPLY_MAP) sync(player);
            return;
        }
        deleteResult = null;
        if (request.action() != Action.CONFIRM_DELETE) deletion = null;
        switch (request.action()) {
            case VIEW_TRIP -> {
                if (!registry() || !request.data().hasUUID("Train")) return;
                var selected = Create.RAILWAYS.trains.get(request.data().getUUID("Train"));
                if (!eligible(player, selected)) return;
                inspectedTrip = NavigationTrips.activeTrip(selected);
                if (inspectedTrip != null) cancelPreview(player);
            }
            case CLOSE_TRIP -> {
                if (inspectedTrip == NavigationTrips.registryTrip(player)) displayedTrip = inspectedTrip;
                inspectedTrip = null;
            }
            case CHECK_MAP -> {
                if (!registry()) return;
                var checkedTrain = train;
                var data = request.data();
                TrainRuntime.previewScheduler().submit(player, this, true, () -> {
                    if (canPreview(player, checkedTrain)) applyMap(player, checkedTrain, data, true);
                    sync(player);
                });
                return;
            }
            case APPLY_MAP -> applyMap(player, train, request.data(), false);
            case CLEAR_DESTINATION -> {
                if (!registry()) return;
                target = null;
                selectedStation = null;
                refreshRegistryPreview(player, train);
            }
            case PICKUP -> {
                if (!registry()) return;
                var key = NavigationStations.position(request.data());
                var station = key == null ? null : stations.get(player, key);
                if (station != null && key.dimension().equals(navigationDimension(player, train))) {
                    pickup = station;
                    refreshRegistryPreview(player, train);
                }
            }
            case SOURCE -> {
                if (mode != Mode.ADMIN) return;
                int index = request.data().getInt("Source");
                if (index < 0 || index >= Source.values().length) return;
                trainSource = Source.values()[index];
                if (trip != null && trip.active()) {
                    cancelPreview(player);
                    preview = null;
                    callPlan = null;
                    previewVersion++;
                    trainId = trip.train();
                    train = Create.RAILWAYS.trains.get(trainId);
                }
                trainPage = 0;
                trainQuery = "";
                if (!eligible(player, train)) {
                    trainId = candidates(player).stream().findFirst().map(value -> value.id).orElse(null);
                }
                if (trip == null || !trip.active()) refreshRegistryPreview(player, Create.RAILWAYS.trains.get(trainId));
            }
            case FILTER_TRAINS -> {
                if (!registry() || trainSource == Source.NEW) return;
                var query = request.data().getString("Query");
                if (query.length() > 64) return;
                if (mode == Mode.PERSONAL && !query.isBlank()) return;
                trainQuery = query.strip().toLowerCase(Locale.ROOT);
                trainPage = 0;
            }
            case TRAIN_PAGE -> {
                if (!registry() || trainSource == Source.NEW) return;
                trainPage = Math.max(0, trainPage + (request.data().getBoolean("Previous") ? -1 : 1));
            }
            case SELECT_TRAIN -> {
                if (!registry() || !request.data().hasUUID("Train")) return;
                var selected = Create.RAILWAYS.trains.get(request.data().getUUID("Train"));
                if (!eligible(player, selected)) return;
                trainId = selected.id;
                refreshRegistryPreview(player, selected);
            }
            case CYCLE_TRAIN -> {
                if (!registry() || trainSource == Source.NEW) return;
                var candidates = candidates(player);
                if (candidates.isEmpty()) return;
                int step = request.data().getBoolean("Previous") ? -1 : 1;
                int index = candidates.indexOf(train);
                trainId = candidates.get(index < 0 ? (step < 0 ? candidates.size() - 1 : 0) : Math.floorMod(index + step, candidates.size())).id;
                refreshRegistryPreview(player, Create.RAILWAYS.trains.get(trainId));
            }
            case CANCEL_DELETE -> { }
            case DELETE_NEAREST, CONFIRM_DELETE -> {
                var level = player.serverLevel();
                if (mode != Mode.SIGN || origin == null || player.isSpectator()
                    || !(level.getBlockEntity(origin.pos()) instanceof CallSignEntity sign)) return;
                long now = level.getGameTime();
                var pending = deletion;
                deletion = null;
                if (now < stations.deleteReadyAt(origin)) {
                    deleteResult = "delete_cooling";
                } else if (request.action() == Action.CONFIRM_DELETE) {
                    if (pending == null || !request.data().hasUUID("Token")
                        || !pending.token().equals(request.data().getUUID("Token"))) {
                        deleteResult = "delete_changed";
                    } else {
                        deleteResult = pending.confirm(player, sign, origin);
                        if (deleteResult.equals("deleted")) {
                            stations.rememberDeletion(origin, now, now + Config.deleteCooldownSeconds() * 20L);
                        }
                    }
                } else if (sign.tryCheckDeletion(now)) {
                    var check = SignTrainRemoval.inspect(player, sign, origin);
                    deletion = check.preview();
                    deleteResult = check.error();
                } else {
                    deleteResult = "delete_retry";
                }
                if (deleteResult != null) {
                    displayedTrip = null;
                    feedback = NavigationTrips.text(deleteResult);
                }
            }
            case CALL -> {
                if (mode != Mode.SIGN || origin == null
                    || !(player.serverLevel().getBlockEntity(origin.pos()) instanceof CallSignEntity sign)) return;
                displayedTrip = null;
                feedback = Component.translatable("skyrail_on_call." + CallSignActions.call(player, sign));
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
                if (registry()) refreshRegistryPreview(player, train);
                else if (target == null) {
                    cancelPreview(player);
                    feedback = NavigationTrips.text("no_route");
                } else queueSelection(player, train);
            }
            case START -> {
                if (registry()) {
                    startRegistry(player, train, request.data());
                    break;
                }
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
                if (mode != Mode.SIGN) preview = NavigationTrips.plan(player.server, train, target, selectedStation);
                if (preview == null || mode == Mode.SIGN && (source == null || callPlan == null)) {
                    feedback = NavigationTrips.text("no_route");
                    break;
                }
                var name = station == null ? Component.literal(target.pos().toShortString()) : station.name(player);
                if (mode == Mode.SIGN) {
                    String result = TemporaryTrains.callNavigation(player, origin, source.track(), callPlan);
                    feedback = Component.translatable("skyrail_on_call." + result);
                    if (TemporaryTrains.accepted(result)) {
                        NavigationTrips.waitForTrain(player, origin, target, selectedStation, name, preview);
                    }
                } else {
                    feedback = NavigationTrips.text(preview.alreadyThere() ? (preview.arrive(train) ? "already_there" : "busy")
                        : NavigationTrips.start(player, train, target, selectedStation, name, preview) ? "travel" : "busy");
                }
            }
            case CANCEL -> {
                if (trip != NavigationTrips.registryTrip(player)) return;
                cancelPreview(player);
                NavigationTrips.cancel(player, trip);
                feedback = null;
                target = null;
                preview = null;
            }
            case RENAME -> {
                String name = request.data().getString("Name").strip();
                if (!TrainTemplates.validStationName(name)) return;
                if (mode == Mode.SIGN && origin != null
                    && player.serverLevel().getBlockEntity(origin.pos()) instanceof CallSignEntity sign
                    && (source != null ? canRename(player, source) : CallSignActions.canRenameUnbound(player, sign))) {
                    CallSignActions.rename(player.serverLevel(), sign, name, player);
                    feedback = NavigationTrips.text("renamed");
                }
            }
            case BACK -> {
                cancelPreview(player);
                if (remoteJourney != null) ClaimMenu.open(player, mode == Mode.ADMIN, returnSearch, remoteJourney.train(), returnPage);
                else if (coordinatesAllowed()) ClaimMenu.open(player, mode == Mode.ADMIN, "");
                else if (mode == Mode.ONBOARD) TrainSettingsMenu.open(player, train);
                return;
            }
        }
        sync(player);
    }

    private Trip trip(ServerPlayer player) {
        if (remoteJourney != null) return remoteJourney.retained() ? remoteJourney : null;
        if (displayedTrip != null && !displayedTrip.retained()) displayedTrip = null;
        if (inspectedTrip != null && inspectedTrip.retained()) {
            var train = inspectedTrip.currentTrain();
            if (eligible(player, train) || !inspectedTrip.active() && mode == Mode.ADMIN)
                return inspectedTrip;
            if (mode == Mode.PERSONAL && train == null && inspectedTrip.missingTrainOwnedBy(player.getUUID())) {
                // 列车移除与任务结算可能发生在不同阶段，等结算后再同步中断结果。
                if (inspectedTrip.phase().equals("interrupted")) return inspectedTrip;
                if (inspectedTrip.active()) return null;
            }
        }
        inspectedTrip = null;
        return registry() ? NavigationTrips.registryTrip(player) : NavigationTrips.get(player, origin, trainId);
    }

    private boolean eligible(ServerPlayer player, Train train) {
        if (train == null || !TrainActivity.onTrack(train) || train.carriages.isEmpty()) return false;
        var data = TemporaryTrains.data(train);
        return switch (trainSource) {
            case CLAIMED -> mode == Mode.ADMIN ? TrainIdentity.from(data) == TrainIdentity.CLAIMED
                : player.getUUID().equals(data.skyrail$claimant());
            case EXISTING -> mode == Mode.ADMIN && TrainIdentity.from(data) == TrainIdentity.TEMPORARY;
            case NEW -> false;
        };
    }

    private List<Train> sourceTrains(ServerPlayer player) {
        return switch (trainSource) {
            case CLAIMED -> TrainRuntime.index().claimedBy(mode == Mode.ADMIN ? null : player.getUUID());
            case EXISTING -> TrainRuntime.index().temporary();
            case NEW -> List.of();
        };
    }

    private List<Train> candidates(ServerPlayer player) {
        return TrainRuntime.syncQueue().byName(sourceTrains(player)).stream()
            .filter(train -> eligible(player, train))
            .toList();
    }

    private static Vec3 railPosition(Train train, TravellingPoint point, ResourceKey<Level> dimension) {
        if (point.edge == null || point.node1 == null || point.edge.isInterDimensional()
            || !dimension.equals(point.node1.getLocation().getDimension()) || point.edge.getLength() <= 0) return null;
        return point.edge.getPosition(train.graph, point.position / point.edge.getLength());
    }

    private CompoundTag trainInfo(ServerPlayer player, Train train, ListTag stations) {
        var row = new CompoundTag();
        row.putUUID("Train", train.id);
        row.putString("Name", encode(train.name, player));
        row.putBoolean("Selected", train.id.equals(trainId));
        if (mode == Mode.ADMIN) row.putString("Owner", TrainStatus.ownerName(player.server, train));
        var movement = TrainStatus.movement(train);
        row.putBoolean("Journey", movement.journey());
        row.putBoolean("Running", movement.running());
        row.putBoolean("Occupied", movement.occupied());
        row.putInt("Cars", train.carriages.size());
        row.putString("Status", encode(NavigationTrips.text(movement.label(mode == Mode.PERSONAL)), player));
        var dimension = navigationDimension(player, train);
        var level = player.server.getLevel(dimension);
        var pos = level == null ? null : TemporaryTrains.position(train, train.carriages.getFirst(), level);
        if (pos != null) {
            row.putString("Location", encode(Component.literal(BlockPos.containing(pos).toShortString()), player));
            if (Math.abs(train.speed) < 0.01) {
                var front = railPosition(train, train.carriages.getFirst().getLeadingPoint(), dimension);
                var rear = railPosition(train, train.carriages.getLast().getTrailingPoint(), dimension);
                double nearest = 1;
                for (var tag : stations) {
                    var station = (CompoundTag) tag;
                    if (!dimension.location().toString().equals(station.getString("Dimension"))) continue;
                    var track = BlockPos.of(station.getLong("Track"));
                    double distance = front == null ? Double.POSITIVE_INFINITY : track.distToCenterSqr(front);
                    if (rear != null) distance = Math.min(distance, track.distToCenterSqr(rear));
                    if (distance >= nearest) continue;
                    nearest = distance;
                    row.putBoolean("AtStation", true);
                    row.putString("Location", station.getString("Name"));
                }
            }
        }
        return row;
    }

    private void syncTrainList(ServerPlayer player, CompoundTag next, ListTag stations) {
        if (trainSource == Source.NEW) {
            focusTrain = false;
            return;
        }
        var entries = candidates(player);
        var selected = Create.RAILWAYS.trains.get(trainId);
        if (eligible(player, selected)) {
            var info = trainInfo(player, selected, stations);
            next.put("SelectedInfo", info);
            if (info.getBoolean("Running") || info.getBoolean("Occupied") && TemporaryTrains.playerTrain(player) != selected)
                next.putBoolean("CanChooseStations", false);
        } else if (trainSource == Source.EXISTING && trainId != null) {
            next.putBoolean("Recycled", true);
        }
        if (!trainQuery.isEmpty()) {
            entries = entries.stream().filter(train -> train.name.getString().toLowerCase(Locale.ROOT).contains(trainQuery)
                || train.id.toString().contains(trainQuery)
                || TrainStatus.ownerName(player.server, train).toLowerCase(Locale.ROOT).contains(trainQuery)).toList();
        }
        int pageSize = mode == Mode.PERSONAL ? 2 : 3;
        int lastPage = Math.max(0, (entries.size() - 1) / pageSize);
        if (focusTrain && selected != null) trainPage = Math.max(0, entries.indexOf(selected)) / pageSize;
        focusTrain = false;
        trainPage = Math.min(trainPage, lastPage);
        next.putInt("TrainPage", trainPage);
        next.putInt("LastTrainPage", lastPage);
        var rows = new ListTag();
        int first = trainPage * pageSize;
        for (var train : entries.subList(first, Math.min(entries.size(), first + pageSize))) {
            var row = train == selected ? next.getCompound("SelectedInfo") : trainInfo(player, train, stations);
            rows.add(row);
        }
        next.put("TrainRows", rows);
    }

    private ResourceKey<Level> navigationDimension(ServerPlayer player, Train train) {
        if (train != null && !train.carriages.isEmpty() && train.graph != null) {
            var point = train.carriages.getFirst().getLeadingPoint();
            if (point.node1 != null) return point.node1.getLocation().getDimension();
        }
        //noinspection resource
        return player.serverLevel().dimension();
    }

    private boolean pickupValid(ServerPlayer player) {
        if (pickup == null) return false;
        var station = NavigationStations.get(player).get(player, pickup.sign());
        return station != null && station.track().equals(pickup.track());
    }

    private NavigationTrips.Plan existingApproach(ServerPlayer player, Train train) {
        if (!eligible(player, train) || !pickupValid(player) || target == null
            || !pickup.sign().dimension().equals(target.dimension()) || pickup.sign().equals(selectedStation)) return null;
        // The passenger leg starts at the pickup station and is planned when the player boards.
        var server = player.getServer();
        return NavigationTrips.plan(server, train, pickup.target(), pickup.sign());
    }

    private void cancelPreview(ServerPlayer player) {
        previewCache.clear();
        TrainRuntime.previewScheduler().cancel(player, this);
        if (pendingApply) {
            pendingApply = false;
            mapAccepted = false;
        }
    }

    private boolean canPreview(ServerPlayer player, Train train) {
        if (discardReplacedTrain()) return false;
        var current = trip(player);
        if (inspectedTrip != null || current != null && current.active()) return false;
        if (mode == Mode.SIGN || trainSource == Source.NEW) return true;
        return train != null && Create.RAILWAYS.trains.get(trainId) == train
            && (!registry() || eligible(player, train) && !TrainActivity.isNavigating(train));
    }

    private boolean refreshRegistryPreview(ServerPlayer player, Train train) {
        pendingApply = false;
        previewVersion++;
        displayedTrip = null;
        preview = null;
        callPlan = null;
        mapCheck = null;
        previewSuccess = false;
        if (pickupValid(player) && target != null && pickup.sign().dimension().equals(target.dimension())
            && !pickup.sign().equals(selectedStation) && (trainSource == Source.NEW || eligible(player, train))) {
            queueSelection(player, train);
            return true;
        }
        cancelPreview(player);
        feedback = NavigationTrips.text(pickup == null ? "choose_pickup" : target == null ? "choose" : "no_route");
        return false;
    }

    private void queueSelection(ServerPlayer player, Train train) {
        feedback = NavigationTrips.text("preview_waiting");
        TrainRuntime.previewScheduler().submit(player, this, false, () -> {
            boolean valid = canPreview(player, train) && target != null && validTarget(player, train);
            if (valid) {
                preview = TrainRuntime.timings().previews.measure(player.server.getTickCount(),
                    () -> calculateSelection(player, train));
            }
            previewSuccess = preview != null;
            feedback = NavigationTrips.text(previewSuccess ? "reachable" : "no_route");
            if (pendingApply) {
                pendingApply = false;
                mapAccepted = valid;
            }
            sync(player);
        });
    }

    @SuppressWarnings("resource")
    private boolean validTarget(ServerPlayer player, Train train) {
        if (registry() && !pickupValid(player)) return false;
        if (!target.dimension().equals(navigationDimension(player, train))) return false;
        if (!exact) return player.serverLevel().dimension().equals(target.dimension())
            && player.serverLevel().getWorldBorder().isWithinBounds(target.pos())
            && !player.serverLevel().isOutsideBuildHeight(target.pos());
        var destination = NavigationStations.get(player).get(player, selectedStation);
        return destination != null && destination.track().equals(target.pos());
    }

    @SuppressWarnings("resource")
    private NavigationTrips.Plan calculateSelection(ServerPlayer player, Train train) {
        if (mode == Mode.SIGN) {
            var source = origin == null ? null : NavigationStations.get(player).get(player, origin);
            callPlan = source == null || source.track().equals(target.pos()) ? null
                : TemporaryTrains.previewStationCall(player, source, NavigationStations.get(player).get(player, selectedStation));
            return callPlan == null ? null : callPlan.plan();
        }
        if (!registry()) return previewCache.existing(player, train, target, selectedStation);
        // 已有列车只预检接站段，乘客上车后才规划后续行程。
        if (trainSource != Source.NEW) return previewCache.existing(player, train, pickup.target(), pickup.sign());
        if (!exact || !pickup.sign().dimension().equals(player.serverLevel().dimension())
            || !hasLoadedChunk(player.serverLevel(), pickup.sign().pos())) return null;
        var destination = NavigationStations.get(player).get(player, selectedStation);
        callPlan = previewCache.spawn(player, pickup, destination);
        return callPlan == null ? null : callPlan.plan();
    }

    @SuppressWarnings("resource")
    private void applyMap(ServerPlayer player, Train train, CompoundTag data, boolean check) {
        if (!registry()) return;
        if (check) {
            mapCheck = new CompoundTag();
            mapCheck.putInt("Request", data.getInt("Request"));
        } else {
            mapCheck = null;
        }
        if (trainSource != Source.NEW && (!eligible(player, train) || TrainActivity.isNavigating(train))) return;
        var stations = NavigationStations.get(player);
        var dimension = navigationDimension(player, train);
        var pickupKey = NavigationStations.position(data.getCompound("Pickup"));
        var boarding = pickupKey == null ? null : stations.get(player, pickupKey);
        if (pickupKey != null && (boarding == null || !dimension.equals(pickupKey.dimension()))) return;

        var destinationKey = NavigationStations.position(data.getCompound("Destination"));
        GlobalPos requested = null;
        if (destinationKey != null) {
            var stop = stations.get(player, destinationKey);
            if (stop == null || !dimension.equals(destinationKey.dimension())) return;
            requested = GlobalPos.of(dimension, stop.track());
        } else if (data.contains("Coordinates", 4)) {
            var level = player.serverLevel();
            var point = BlockPos.of(data.getLong("Coordinates"));
            if (trainSource == Source.NEW || !dimension.equals(level.dimension())
                || !level.getWorldBorder().isWithinBounds(point) || level.isOutsideBuildHeight(point)) return;
            requested = GlobalPos.of(dimension, point);
        }
        if (boarding == null && requested == null) return;
        if (check) {
            if (boarding == null || requested == null || boarding.sign().equals(destinationKey)) return;
            if (trainSource == Source.NEW) {
                if (!dimension.equals(player.serverLevel().dimension()) || !hasLoadedChunk(player.serverLevel(), boarding.sign().pos())) return;
                var call = TrainRuntime.timings().previews.measure(player.server.getTickCount(),
                    () -> previewCache.spawn(player, boarding, stations.get(player, destinationKey)));
                if (call != null) mapCheck.putLongArray("RouteCurves", call.previewGeometry());
            } else {
                var plan = TrainRuntime.timings().previews.measure(player.server.getTickCount(),
                    () -> previewCache.existing(player, train, boarding.target(), boarding.sign()));
                if (plan != null) mapCheck.putLongArray("RouteCurves", plan.geometry());
            }
            mapCheck.putLong("PickupTrack", boarding.track().asLong());
            mapCheck.putLong("Target", requested.pos().asLong());
            return;
        }
        pickup = boarding;
        target = requested;
        selectedStation = destinationKey;
        exact = destinationKey != null;
        coordinateRevision = mapRequest;
        pendingApply = refreshRegistryPreview(player, train);
        mapAccepted = !pendingApply;
    }

    private void startRegistry(ServerPlayer player, Train train, CompoundTag data) {
        previewSuccess = false;
        if (!data.contains("PreviewVersion", 3) || data.getInt("PreviewVersion") != previewVersion
            || preview == null || NavigationTrips.busy(player, trainId)) {
            feedback = NavigationTrips.text("busy");
            return;
        }
        var station = exact ? NavigationStations.get(player).get(player, selectedStation) : null;
        if (!pickupValid(player) || exact && (station == null || !station.track().equals(target.pos()))) {
            refreshRegistryPreview(player, train);
            return;
        }
        var name = station == null ? Component.literal(target.pos().toShortString()) : station.name(player);
        if (trainSource == Source.NEW) {
            //noinspection resource
            if (mode != Mode.ADMIN || callPlan == null || !pickup.sign().dimension().equals(player.serverLevel().dimension())
                || !hasLoadedChunk(player.serverLevel(), pickup.sign().pos())) {
                feedback = NavigationTrips.text("no_route");
                return;
            }
            String result = TemporaryTrains.callNavigation(player, pickup.sign(), pickup.track(), callPlan);
            feedback = Component.translatable("skyrail_on_call." + result);
            if (TemporaryTrains.accepted(result)) {
                NavigationTrips.waitForTrain(player, pickup.sign(), target, selectedStation, name, preview, true);
                pendingSpawn = NavigationTrips.registryTrip(player);
            }
            return;
        }
        var approach = existingApproach(player, train);
        if (approach == null) {
            refreshRegistryPreview(player, train);
        } else if (NavigationTrips.dispatch(player, train, pickup, target, selectedStation, name, approach, mode == Mode.ADMIN)) {
            feedback = NavigationTrips.text("pickup");
        } else {
            feedback = NavigationTrips.text("busy");
        }
    }

    private static boolean canRename(ServerPlayer player, NavigationStations.Station source) {
        return player.hasPermissions(2) || player.getUUID().equals(source.owner());
    }

    public void invalidateTrains(boolean listChanged, Set<UUID> selected) {
        if (listChanged && registry() || trainId != null && selected.contains(trainId))
            lastUpdate = Long.MIN_VALUE;
    }

    // 同 UUID 的新车必须重新选择，旧车的路线与确认版本不能沿用。
    private boolean discardReplacedTrain() {
        if (observedTrain == null || !observedTrain.id.equals(trainId)
            || Create.RAILWAYS.trains.get(trainId) == observedTrain) return false;
        if (viewer != null) cancelPreview(viewer);
        mapAccepted = false;
        observedTrain = null;
        trainId = null;
        preview = null;
        callPlan = null;
        mapCheck = null;
        previewSuccess = false;
        previewVersion++;
        snapshotRevision = -1;
        fullReason = Metric.REFERENCE;
        feedback = NavigationTrips.text("choose");
        return true;
    }

    @Override
    public void broadcastChanges() {
        super.broadcastChanges();
        // initMenu 注册监听器时 containerMenu 仍是旧菜单，不能提前消耗首次刷新。
        if (viewer == null || viewer.containerMenu != this) return;
        long now = viewer.server.overworld().getGameTime();
        boolean expired = snapshot.contains("Phase") && (inspectedTrip != null
            ? !inspectedTrip.retained() : displayedTrip != null && !displayedTrip.retained());
        if (expired || lastUpdate == Long.MIN_VALUE || now - lastUpdate >= Performance.NAVIGATION.get()) {
            lastUpdate = now;
            sync(viewer);
        }
    }

    @SuppressWarnings("resource")
    private void sync(ServerPlayer player) {
        long started = System.nanoTime();
        discardReplacedTrain();
        var next = new CompoundTag();
        var data = NavigationStations.get(player);
        var source = origin == null ? null : data.get(player, origin);
        if (mode == Mode.SIGN && origin != null && stillValid(player)
            && player.serverLevel().getBlockEntity(origin.pos()) instanceof CallSignEntity sign) {
            next.putLong("DeleteReadyAt", data.deleteReadyAt(origin));
            if (source == null && sign.track() != null) source = data.discover(player, sign);
        }
        var trip = trip(player);
        boolean showTrip = trip != null && (trip == inspectedTrip || trip.active() || trip == displayedTrip || target == null && feedback == null && displayedTrip == null);
        if (showTrip && trip != inspectedTrip && trip != displayedTrip) {
            cancelPreview(player);
            displayedTrip = trip;
            target = null;
            selectedStation = null;
            pickup = null;
            feedback = null;
            deleteResult = null;
            preview = null;
            callPlan = null;
            mapCheck = null;
            previewSuccess = false;
            previewVersion++;
        }
        if (pendingSpawn != null) {
            if (!pendingSpawn.active() || !pendingSpawn.retained()) pendingSpawn = null;
            else if (pendingSpawn.currentTrain() != null) {
                trainSource = Source.EXISTING;
                trainId = pendingSpawn.train();
                trainQuery = "";
                focusTrain = true;
                pendingSpawn = null;
            }
        }
        var train = showTrip ? trip.currentTrain() : Create.RAILWAYS.trains.get(trainId);
        boolean personalTrainSelected = mode == Mode.PERSONAL && eligible(player, Create.RAILWAYS.trains.get(trainId));
        if (mode == Mode.PERSONAL && !showTrip && !personalTrainSelected) {
            train = null;
            if (trainId != null) {
                trainId = null;
                refreshRegistryPreview(player, null);
            }
        }
        var dimension = showTrip ? trip.target.dimension() : navigationDimension(player, train);
        if (registry() && remoteJourney == null) {
            if (focusTrain && mode == Mode.ADMIN && showTrip && trip.active() && trip.train() == null) {
                trainSource = Source.NEW;
                pendingSpawn = trip;
            }
            if (focusTrain && showTrip && trip.active() && train != null && inspectedTrip == null) {
                if (mode == Mode.ADMIN && TrainIdentity.of(train) == TrainIdentity.TEMPORARY) trainSource = Source.EXISTING;
                if (eligible(player, train)) trainId = train.id;
            }
            if (mode == Mode.PERSONAL) {
                next.putBoolean("PersonalTrainSelected", personalTrainSelected);
                next.putBoolean("HasPersonalTrains", personalTrainSelected
                    || sourceTrains(player).stream().anyMatch(candidate -> eligible(player, candidate)));
            }
            next.putBoolean("CanChooseStations", trainSource == Source.NEW || eligible(player, Create.RAILWAYS.trains.get(trainId)));
            next.putInt("TrainSource", trainSource.ordinal());
            if (mapCheck != null) next.put("MapCheck", mapCheck);
            next.putBoolean("PreviewSuccess", previewSuccess);
            next.putInt("PreviewVersion", previewVersion);
            if (!pendingApply) next.putInt("MapRequest", mapRequest);
            next.putBoolean("MapAccepted", mapAccepted);
            var boarding = showTrip ? trip.pickupStation() : pickup;
            if (showTrip && boarding == null && trip.origin != null) boarding = data.get(player, trip.origin);
            if (boarding != null) {
                if (showTrip ? trip.approachingPickup() : trainSource != Source.NEW) {
                    next.putBoolean("Approach", true);
                }
                next.put("Pickup", NavigationStations.position(boarding.sign()));
                next.putLong("PickupTrack", boarding.track().asLong());
                next.putString("PickupName", encode(boarding.name(player), player));
                if (train == null) next.putLong("Center", boarding.track().asLong());
            }
        }
        next.putString("Dimension", dimension.location().toString());
        if (origin != null) next.put("Origin", NavigationStations.position(origin));
        if (source != null) {
            next.putLong("Center", source.track().asLong());
            next.putString("Source", encode(source.name(player), player));
            if (mode == Mode.SIGN) {
                next.put("Pickup", NavigationStations.position(source.sign()));
                next.putLong("PickupTrack", source.track().asLong());
                next.putString("PickupName", next.getString("Source"));
            }
            next.putBoolean("Rename", canRename(player, source));
        } else if (mode == Mode.SIGN && origin != null && origin.dimension().equals(player.serverLevel().dimension())
            && player.serverLevel().getBlockEntity(origin.pos()) instanceof CallSignEntity sign && sign.track() == null) {
            if (sign.localName() != null) {
                String name = encode(sign.localName().component(player.registryAccess()), player);
                next.putString("Source", name);
                next.putString("PickupName", name);
            }
            next.putBoolean("Rename", CallSignActions.canRenameUnbound(player, sign));
        }
        if (train != null) {
            next.putString("Train", encode(train.name, player));
            var level = player.server.getLevel(dimension);
            var pos = level == null || train.carriages.isEmpty() ? null
                : TemporaryTrains.position(train, train.carriages.getFirst(), level);
            if (pos != null) {
                next.putLong("Vehicle", BlockPos.containing(pos).asLong());
                if (source == null) next.putLong("Center", BlockPos.containing(pos).asLong());
            }
        }
        refreshStations(player, data, source, dimension);
        next.put("Stations", stationList);
        if (registry() && remoteJourney == null) {
            syncTrainList(player, next, stationList);
            if (showTrip && train != null && !train.carriages.isEmpty() && train.id.equals(trainId)) {
                var info = next.getCompound("SelectedInfo");
                if (info.contains("Location")) next.putString("TripLocation", info.getString("Location"));
            }
        }
        if (deletion != null) {
            long now = player.serverLevel().getGameTime();
            if (trip != null && trip.active() || player.isSpectator()) {
                deletion = null;
            } else if (now >= deletion.expiresAt() || now < data.deleteReadyAt(origin)) {
                deletion = null;
                deleteResult = "delete_changed";
                feedback = NavigationTrips.text(deleteResult);
            } else {
                next.putUUID("DeleteToken", deletion.token());
                next.putString("DeleteName", encode(deletion.name(), player));
                next.putDouble("DeleteDistance", deletion.distance());
            }
        }
        if (deleteResult != null) next.putBoolean("Deleted", deleteResult.equals("deleted"));
        if (feedback != null) next.putString("Feedback", encode(feedback, player));
        else if (mode == Mode.SIGN && !showTrip) {
            var binding = source == null ? Component.translatable("skyrail_on_call.unbound")
                : Component.translatable("skyrail_on_call.bound", source.track().toShortString());
            next.putString("Feedback", encode(binding, player));
        }
        if (target != null && !showTrip) {
            next.putLong("Target", target.pos().asLong());
            if (exact) next.put("Selected", NavigationStations.position(selectedStation));
            else next.putInt("Revision", coordinateRevision);
        }
        if (showTrip && trip != null) {
            if (trip.train() == null && trip.active()) {
                next.putBoolean("AwaitingTrain", true);
                next.putInt("QueuePosition", TemporaryTrains.queuePosition(trip.origin, player.getUUID()));
            }
            if (trip.phase().equals("arrived")) next.putDouble("Remaining", 0);
            next.putString("Phase", trip.phase());
            if (!trip.passingStatus().isEmpty()) next.putString("Passing", trip.passingStatus());
            if (trip.active() && train != null && TrainStatus.trafficWait(train))
                next.putBoolean("TrafficWait", true);
            if (trip.failure() != null) next.putString("Failure", encode(trip.failure(), player));
            if (trip.destinationSign() != null) next.put("Selected", NavigationStations.position(trip.destinationSign()));
            next.putBoolean("Active", trip.active());
            next.putBoolean("ReadOnly", trip != NavigationTrips.registryTrip(player));
            if (trip == inspectedTrip) next.putUUID("Inspecting", trip.train());
            next.putString("Destination", encode(trip.name, player));
            next.putLong("Target", trip.target.pos().asLong());
            if (!next.contains("Center")) next.putLong("Center", trip.target.pos().asLong());
            if (!next.contains("Passing") && (trip.phase().equals("travel") || trip.phase().equals("pickup")) && train != null) {
                next.putDouble("Remaining", Math.abs(train.navigation.distanceToDestination));
            }
        }
        var plan = showTrip && trip != null ? trip.plan() : preview;
        if (plan != null) {
            next.putBoolean("Ready", !showTrip && (!registry() || next.getBoolean("CanChooseStations")));
            next.putLong("Parking", BlockPos.containing(plan.end()).asLong());
            next.putDouble("Distance", Math.abs(plan.path().distance));
            var geometry = !showTrip && callPlan != null ? callPlan.previewGeometry() : plan.geometry();
            if (snapshot.get("RouteCurves") instanceof LongArrayTag previous
                && previous.getAsLongArray() == geometry) {
                next.put("RouteCurves", previous);
            } else {
                next.putLongArray("RouteCurves", geometry);
            }
        }
        observedTrain = trainId == null ? null : Create.RAILWAYS.trains.get(trainId);
        var mode = SnapshotPolicy.navigation(snapshotRevision, snapshot, next);
        if (initialSync && mode == SnapshotPolicy.Menu.SKIP) mode = SnapshotPolicy.Menu.PATCH;
        boolean skip = mode == SnapshotPolicy.Menu.SKIP;
        TrainRuntime.syncQueue().snapshotBuilt(System.nanoTime() - started, skip);
        var scheduler = TrainRuntime.navigationScheduler();
        if (skip) {
            scheduler.cancel(player, this);
            return;
        }
        var reason = snapshotRevision == Integer.MAX_VALUE ? Metric.VERSION : fullReason;
        var update = NavigationPayload.prepare(containerId, snapshotRevision, snapshot, next, mode, reason);
        Train expected = observedTrain;
        boolean firstSnapshot = initialSync || snapshotRevision < 0;
        long submitted = firstSnapshot ? System.nanoTime() : 0;
        scheduler.submit(player, this, update.bytes(), recovering, () -> {
            if (expected != null && Create.RAILWAYS.trains.get(expected.id) != expected) {
                lastUpdate = Long.MIN_VALUE;
                return false;
            }
            NetworkGateway.send(player, update.packet());
            if (firstSnapshot) {
                TrainRuntime.debug().record("菜单首包", "player=" + player.getUUID() + " menu=" + containerId
                    + " mode=" + this.mode + " origin=" + origin + " stations=" + next.getList("Stations", 10).size()
                    + " reason=" + update.reason() + " baseToken=" + baseToken + " token=" + openingToken
                    + " recovery=" + recovering
                    + " bytes=" + update.bytes() + " buildUs=" + (submitted - started) / 1000
                    + " queueAndSendUs=" + (System.nanoTime() - submitted) / 1000);
            }
            var diagnostics = TrainRuntime.traffic().diagnostics;
            diagnostics.count(update.reason());
            if (recovering) diagnostics.count(Metric.RESYNC);
            if (update.revision() == 0 && update.reason() != Metric.INITIAL) {
                diagnostics.count(Metric.NAV_FULL);
                TrainRuntime.syncQueue().fullFallback();
            }
            snapshotRevision = update.revision();
            snapshot = next;
            rememberOpening();
            fullReason = Metric.MISSING;
            recovering = false;
            return true;
        });
    }

    private void refreshStations(ServerPlayer player, NavigationStations data, NavigationStations.Station source,
                                  ResourceKey<Level> dimension) {
        long now = player.server.overworld().getGameTime();
        var track = source == null ? null : source.track();
        // 个人发现集合只追加，站点移除、改名和轨道变化由共享版本覆盖。
        var discovered = data.discovered(player);
        if (snapshotRevision >= 0 && stationRevision == data.revision() && discoveredCount == discovered.size()
            && dimension.equals(stationDimension)
            && Objects.equals(track, sourceTrack) && now >= stationCheckedAt && now - stationCheckedAt < STATION_VERIFY_TICKS) {
            TrainRuntime.syncQueue().stationReuse();
            return;
        }
        int count = 0;
        boolean changed = false;
        for (var pos : discovered) {
            if (count >= 2048) break;
            var station = data.get(player, pos);
            if (station == null) continue;
            var level = player.server.getLevel(pos.dimension());
            var name = station.name(player);
            boolean available = (mode != Mode.SIGN || track != null && !track.equals(station.track()))
                && dimension.equals(pos.dimension())
                && level != null && (StationBindings.get(level).at(pos.pos()) != null
                    || !hasLoadedChunk(level, station.track()) || TemporaryTrains.isCallStop(level, station.track()));
            var old = count < stationRows.size() ? stationRows.get(count) : null;
            if (old == null || !old.station.equals(station) || !Objects.equals(old.name, name) || old.available != available) {
                var tag = NavigationStations.position(pos);
                tag.putLong("Track", station.track().asLong());
                tag.putString("Name", encode(name, player));
                tag.putBoolean("Available", available);
                var row = new StationRow(station, name, available, tag);
                if (old == null) stationRows.add(row);
                else stationRows.set(count, row);
                changed = true;
            }
            count++;
        }
        if (changed || count != stationRows.size()) {
            stationRows.subList(count, stationRows.size()).clear();
            stationList = new ListTag();
            for (var row : stationRows) stationList.add(row.tag);
        }
        // 查询期间可能补齐站名或修正轨道，记录完成后的版本。
        discoveredCount = discovered.size();
        stationRevision = data.revision();
        stationDimension = dimension;
        sourceTrack = track;
        stationCheckedAt = now;
    }

    private static String encode(Component text, ServerPlayer player) {
        return Component.Serializer.toJson(text, player.registryAccess());
    }
}
