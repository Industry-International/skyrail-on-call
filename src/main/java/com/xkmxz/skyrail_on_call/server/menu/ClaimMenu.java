package com.xkmxz.skyrail_on_call.server.menu;

import com.simibubi.create.Create;
import com.simibubi.create.content.trains.entity.Train;
import com.xkmxz.skyrail_on_call.config.Config;
import com.xkmxz.skyrail_on_call.config.TrainNames;
import com.xkmxz.skyrail_on_call.server.train.claim.TrainClaims;
import com.xkmxz.skyrail_on_call.server.train.lifecycle.TemporaryTrains;
import com.xkmxz.skyrail_on_call.server.train.navigation.NavigationTrips;
import com.xkmxz.skyrail_on_call.server.train.navigation.RegistryTrainControls;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainIdentity;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainRuntime;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainStatus;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import javax.annotation.Nonnull;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.DataSlot;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemLore;

public final class ClaimMenu extends AbstractContainerMenu {
    public static final int PAGE_SIZE = 5;
    public static final int LIST = 5, NEARBY = 6, PREVIOUS = 7, NEXT = 8, BACK = 9,
        ADMIN = 10, PAY = 11, CHOOSE_OWNER = 12, RELEASE = 13, DELETE = 14,
        CONFIRM_RELEASE = 15, CONFIRM_DELETE = 16, ASSIGN = 17, REMOTE_CALL = 18, EMERGENCY_STOP = 19,
        NAVIGATION = 20, VIEW_JOURNEY = 21;
    public enum View { LIST, NEARBY, RELEASE, DELETE, RECIPIENTS }
    private static final int DETAIL = PAGE_SIZE;
    private static final int FOOTER = PAGE_SIZE + 1;

    private final SimpleContainer display = new SimpleContainer(PAGE_SIZE + 2);
    private final DataSlot view = DataSlot.standalone();
    private final DataSlot rowSelection = DataSlot.standalone();
    private final DataSlot pageFlags = DataSlot.standalone();
    private final boolean admin;
    private final boolean showsAdmin;
    private String search;
    private List<Train> visible = List.of();
    private List<UUID> recipients = List.of();
    private Train selected;
    private ServerPlayer viewer;
    private boolean trainsDirty;
    private boolean deletingNearby;
    private UUID recipient;
    private Component trainActionFeedback;
    private int page;
    private int lastPage;

    public static int open(ServerPlayer player, boolean admin, String search) {
        return open(player, admin, search, null, 0);
    }

    static int open(ServerPlayer player, boolean admin, String search, UUID selected, int page) {
        boolean authorized = player.hasPermissions(2);
        if (admin && !authorized) {
            return 0;
        }
        return player.openMenu(new SimpleMenuProvider((id, inventory, viewer) -> {
            var menu = new ClaimMenu(id, admin, authorized, search);
            menu.viewer = player;
            menu.selected = selected == null ? null : Create.RAILWAYS.trains.get(selected);
            menu.page = page;
            menu.refresh(player);
            return menu;
        }, TrainClaims.message(admin ? "admin_title" : "personal_title")), buffer -> {
            buffer.writeBoolean(admin);
            buffer.writeBoolean(authorized);
            buffer.writeUtf(search);
        }).isPresent() ? 1 : 0;
    }

    public ClaimMenu(int id, @SuppressWarnings("unused") Inventory inventory,
                     RegistryFriendlyByteBuf buffer) {
        this(id, buffer.readBoolean(), buffer.readBoolean(), buffer.readUtf());
    }

    private ClaimMenu(int id, boolean admin, boolean showsAdmin, String search) {
        super(ClaimMenuTypes.MANAGEMENT.get(), id);
        this.admin = admin;
        this.showsAdmin = showsAdmin;
        this.search = search;
        addDataSlot(view);
        addDataSlot(rowSelection);
        addDataSlot(pageFlags);
        for (int index = 0; index < display.getContainerSize(); index++) {
            addSlot(new Slot(display, index, -10000, -10000) {
                @Override
                public boolean isActive() {
                    return false;
                }
            });
        }
    }

    public boolean isAdmin() { return admin; }
    public boolean showsAdmin() { return showsAdmin; }
    public String search() { return search; }
    public View view() { return View.values()[view.get()]; }
    public boolean nearby() {
        return view() == View.NEARBY || view() == View.RECIPIENTS || view() == View.DELETE && deletingNearby;
    }
    public boolean showsTrainControls() {
        return view() == View.LIST || admin && view() == View.NEARBY;
    }

    public int selectedRow() { return rowSelection.get() - 1; }
    public boolean hasPrevious() { return (pageFlags.get() & 1) != 0; }
    public boolean hasNext() { return (pageFlags.get() & 2) != 0; }
    public boolean hasRemoteJourney() { return (pageFlags.get() & 8) != 0; }
    public ItemStack row(int index) { return display.getItem(index); }
    public ItemStack detail() { return display.getItem(DETAIL); }
    public List<Component> footer() { return display.getItem(FOOTER).getOrDefault(DataComponents.LORE, ItemLore.EMPTY).lines(); }

    @Override
    public boolean stillValid(@Nonnull Player player) {
        return player.isAlive() && (!(player instanceof ServerPlayer) || !admin || player.hasPermissions(2));
    }

    @Override
    @Nonnull
    public ItemStack quickMoveStack(@Nonnull Player player, int slot) {
        return ItemStack.EMPTY;
    }

    @Override
    public void clicked(int slot, int button, @Nonnull ClickType type, @Nonnull Player viewer) {
        if (viewer instanceof ServerPlayer) {
            broadcastFullState();
        }
    }

    public void search(ServerPlayer player, String query) {
        if (stillValid(player) && (view() == View.LIST || view() == View.NEARBY)) {
            search = query.strip();
            reset(view());
            refresh(player);
        }
    }

    @Override
    public boolean clickMenuButton(@Nonnull Player viewer, int action) {
        if (!(viewer instanceof ServerPlayer player) || !stillValid(player)) {
            return false;
        }
        Train train = selected;
        if (train != null && Create.RAILWAYS.trains.get(train.id) != train) {
            reset(nearby() ? View.NEARBY : View.LIST);
            refresh(player);
            return false;
        }
        switch (action) {
            case LIST -> reset(View.LIST);
            case NEARBY -> reset(View.NEARBY);
            case PREVIOUS, NEXT -> {
                if (view() == View.RELEASE || view() == View.DELETE) return false;
                page = Math.clamp(page + (action == PREVIOUS ? -1 : 1), 0, lastPage);
            }
            case BACK -> {
                switch (view()) {
                    case RELEASE -> view.set(View.LIST.ordinal());
                    case DELETE -> view.set((deletingNearby ? View.NEARBY : View.LIST).ordinal());
                    case RECIPIENTS -> {
                        page = 0;
                        recipient = null;
                        view.set(View.NEARBY.ordinal());
                    }
                    case LIST, NEARBY -> reset(view());
                }
            }
            case ADMIN -> {
                return !admin && showsAdmin && player.hasPermissions(2) && open(player, true, "") != 0;
            }
            case PAY -> {
                return view() == View.NEARBY && canPreview(player, train) && ClaimPaymentMenu.open(player, train) != 0;
            }
            case CHOOSE_OWNER -> {
                if (!admin || view() != View.NEARBY || !canPreview(player, train)) return false;
                page = 0;
                view.set(View.RECIPIENTS.ordinal());
            }
            case RELEASE, DELETE -> {
                if (action == RELEASE && view() != View.LIST) return false;
                if (!showsTrainControls() || !canPreview(player, train)) return false;
                deletingNearby = view() == View.NEARBY;
                view.set((action == RELEASE ? View.RELEASE : View.DELETE).ordinal());
            }
            case CONFIRM_RELEASE -> {
                if (view() != View.RELEASE) return false;
                if (TrainClaims.release(player, train, admin)) reset(View.LIST);
            }
            case CONFIRM_DELETE -> {
                if (view() != View.DELETE) return false;
                if (deletingNearby) {
                    if (admin && TrainClaims.deleteNearby(player, train)) reset(View.NEARBY);
                } else if (TrainClaims.delete(player, train, admin)) reset(View.LIST);
            }
            case NAVIGATION -> {
                if (view() != View.LIST && (admin || view() != View.NEARBY)) return false;
                return NavigationMenu.open(player, admin ? NavigationMenu.Mode.ADMIN : NavigationMenu.Mode.PERSONAL,
                    null, view() == View.LIST && canPreview(player, train) && !train.invalid ? train : null);
            }
            case VIEW_JOURNEY -> {
                if (view() != View.LIST || !canPreview(player, train) || train.invalid) return false;
                var trip = NavigationTrips.remoteCallTrip(player, train.id);
                return trip != null && NavigationMenu.openRemoteJourney(player, admin, trip, search, page);
            }
            case REMOTE_CALL, EMERGENCY_STOP -> {
                if (!showsTrainControls()) return false;
                if (!canPreview(player, train) || train.invalid) {
                    player.sendSystemMessage(TrainClaims.message("unavailable"));
                    refresh(player);
                    return false;
                }
                trainActionFeedback = action == REMOTE_CALL
                    ? RegistryTrainControls.call(player, train) : RegistryTrainControls.emergencyStop(train);
                player.sendSystemMessage(trainActionFeedback);
            }
            case ASSIGN -> {
                if (!admin || view() != View.RECIPIENTS || recipient == null) return false;
                ServerPlayer owner = player.server.getPlayerList().getPlayer(recipient);
                if (owner == null) {
                    player.sendSystemMessage(TrainClaims.message("owner_offline"));
                } else if (TrainClaims.assign(player, owner, train)) {
                    reset(View.LIST);
                }
            }
            default -> {
                if (action < 0 || action >= PAGE_SIZE) return false;
                if (view() == View.RECIPIENTS && action < recipients.size()) {
                    recipient = recipients.get(action);
                } else if ((view() == View.LIST || view() == View.NEARBY) && action < visible.size()) {
                    selected = visible.get(action);
                    trainActionFeedback = null;
                }
            }
        }
        refresh(player);
        return true;
    }

    private void reset(View next) {
        selected = null;
        deletingNearby = false;
        recipient = null;
        trainActionFeedback = null;
        page = 0;
        view.set(next.ordinal());
    }

    public void invalidateTrains(boolean listChanged, Set<UUID> changed) {
        if (listChanged || selected != null && changed.contains(selected.id)) trainsDirty = true;
    }

    @Override
    public void broadcastChanges() {
        if (trainsDirty && viewer != null && stillValid(viewer)) refresh(viewer);
        else super.broadcastChanges();
    }

    private void refresh(ServerPlayer player) {
        trainsDirty = false;
        display.clearContent();
        visible = List.of();
        recipients = List.of();
        Train train = selected;
        if (train != null && (Create.RAILWAYS.trains.get(train.id) != train || !canPreview(player, train))) {
            reset(nearby() ? View.NEARBY : View.LIST);
            train = null;
        }
        if (train != null) {
            display.setItem(DETAIL, preview(player, train));
        }
        if (view() == View.RECIPIENTS) {
            var online = player.server.getPlayerList().getPlayers();
            if (recipient != null && online.stream().noneMatch(owner -> recipient.equals(owner.getUUID()))) {
                recipient = null;
            }
            var current = slice(online);
            recipients = current.stream().map(ServerPlayer::getUUID).toList();
            for (int index = 0; index < current.size(); index++) {
                ServerPlayer owner = current.get(index);
                display.setItem(index, icon(owner.getDisplayName(), List.of(quota(owner))));
            }
            rowSelection.set(recipients.indexOf(recipient == null ? player.getUUID() : recipient) + 1);
            if (recipient == null) rowSelection.set(0);
        } else {
            renderList(player);
        }
        boolean hasRemoteJourney = view() == View.LIST && train != null && !train.invalid
            && NavigationTrips.remoteCallTrip(player, train.id) != null;
        pageFlags.set((page > 0 ? 1 : 0) | (page < lastPage ? 2 : 0) | (recipient != null ? 4 : 0)
            | (hasRemoteJourney ? 8 : 0));
        var price = TrainClaims.costFor(selected);
        List<Component> footer = new ArrayList<>(List.of(quota(player),
            TrainClaims.message("page", page + 1, lastPage + 1),
            TrainClaims.message(selected == null ? "default_price" : "price", price.count(), price.item().getDescription())));
        if (trainActionFeedback != null) {
            footer.add(trainActionFeedback);
        }
        display.setItem(FOOTER, icon(Component.empty(), footer));
        super.broadcastChanges();
    }

    public boolean hasRecipient() { return (pageFlags.get() & 4) != 0; }

    private void renderList(ServerPlayer player) {
        List<Train> trains = nearby()
            ? TemporaryTrains.locate(player.serverLevel(), player.position(), TrainClaims.RADIUS).stream()
                .map(TemporaryTrains.LocatedTrain::train).toList()
            : TrainRuntime.index().claimedBy(admin ? null : player.getUUID()).stream()
                .filter(train -> canPreview(player, train))
                .sorted(Comparator.comparing((Train train) -> train.name.getString()).thenComparing(train -> train.id))
                .toList();
        String query = search.toLowerCase(Locale.ROOT);
        List<Train> current = slice(trains.stream().filter(train -> matches(player, train, query)).toList());
        visible = current;
        rowSelection.set(selected == null ? 0 : visible.indexOf(selected) + 1);
        for (int index = 0; index < current.size(); index++) {
            display.setItem(index, preview(player, current.get(index)));
        }
    }

    private boolean matches(ServerPlayer player, Train train, String query) {
        return query.isEmpty() || TrainNames.matches(train.name, query)
            || train.id.toString().contains(query) || TrainStatus.ownerName(player.server, train).toLowerCase(Locale.ROOT).contains(query);
    }

    private boolean canPreview(ServerPlayer player, Train train) {
        if (train == null) return false;
        if (nearby()) return TrainClaims.isNearbyTemporary(player.serverLevel(), player.position(), train);
        return TrainIdentity.of(train) == TrainIdentity.CLAIMED
            && (admin || TrainClaims.isOwner(train, player.getUUID()));
    }

    private <T> List<T> slice(List<T> entries) {
        lastPage = Math.max(0, (entries.size() - 1) / PAGE_SIZE);
        page = Math.min(page, lastPage);
        int from = page * PAGE_SIZE;
        return List.copyOf(entries.subList(from, Math.min(from + PAGE_SIZE, entries.size())));
    }

    private ItemStack preview(ServerPlayer player, Train train) {
        var location = TrainClaims.location(player, train);
        List<Component> lines = new ArrayList<>();
        lines.add(TrainClaims.message("owner", TemporaryTrains.data(train).skyrail$claimant() == null
            ? TrainClaims.message("unclaimed") : Component.literal(TrainStatus.ownerName(player.server, train))));
        lines.add(location == null ? TrainClaims.message("unknown_location")
            : TrainClaims.message("location", location.dimension().location().toString(), location.pos().toShortString()));
        lines.add(TrainClaims.message("carriages", train.carriages.size()));
        lines.add(TrainClaims.message(TrainStatus.occupied(train) ? "has_passengers" : "empty_train"));
        lines.add(Component.literal(train.id.toString()));
        return icon(train.name, lines);
    }

    private static Component quota(ServerPlayer player) {
        return TrainClaims.message("quota", TrainRuntime.index().claimedBy(player.getUUID()).size(), Config.claimLimit());
    }

    private static ItemStack icon(Component name, List<Component> lore) {
        ItemStack stack = new ItemStack(Items.PAPER);
        stack.set(DataComponents.CUSTOM_NAME, name);
        stack.set(DataComponents.LORE, new ItemLore(lore));
        return stack;
    }
}
