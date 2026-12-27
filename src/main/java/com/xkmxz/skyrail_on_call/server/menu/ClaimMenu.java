package com.xkmxz.skyrail_on_call.server.menu;

import com.simibubi.create.Create;
import com.simibubi.create.content.trains.entity.Train;
import com.xkmxz.skyrail_on_call.config.Config;
import com.xkmxz.skyrail_on_call.server.train.claim.TrainClaims;
import com.xkmxz.skyrail_on_call.server.train.lifecycle.TemporaryTrains;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import javax.annotation.Nonnull;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemLore;

public final class ClaimMenu extends ChestMenu {
    private static final int PAGE_SIZE = 45;
    private final SimpleContainer buttons;
    private final boolean admin;
    private final String search;
    private List<UUID> visible = List.of();
    private List<ServerPlayer> recipients = List.of();
    private UUID selected;
    private boolean nearby;
    private boolean choosingOwner;
    private boolean confirmingDelete;
    private int page;

    public static int open(ServerPlayer player, boolean admin, String search) {
        if (admin && !player.hasPermissions(2)) {
            return 0;
        }
        return player.openMenu(new SimpleMenuProvider((id, inventory, viewer) ->
            new ClaimMenu(id, player, new SimpleContainer(54), admin, search),
            TrainClaims.message(admin ? "admin_title" : "personal_title"))).isPresent() ? 1 : 0;
    }

    private ClaimMenu(int id, ServerPlayer player, SimpleContainer buttons, boolean admin, String search) {
        super(MenuType.GENERIC_9x6, id, player.getInventory(), buttons, 6);
        this.buttons = buttons;
        this.admin = admin;
        this.search = search.toLowerCase(Locale.ROOT);
        render(player);
    }

    @Override
    public boolean stillValid(@Nonnull Player player) {
        return !admin || player.hasPermissions(2);
    }

    @Override
    @Nonnull
    public ItemStack quickMoveStack(@Nonnull Player player, int slot) {
        return ItemStack.EMPTY;
    }

    @Override
    public void clicked(int slot, int button, @Nonnull ClickType type, @Nonnull Player viewer) {
        if (!(viewer instanceof ServerPlayer player) || !stillValid(player)
            || type != ClickType.PICKUP || button != 0 || slot < 0 || slot >= 54) {
            broadcastFullState();
            return;
        }
        if (slot == 45 || slot == 53) {
            page = Math.max(0, page + (slot == 45 ? -1 : 1));
        } else if (slot == 46 || slot == 47) {
            nearby = slot == 47;
            resetSelection();
        } else if (slot == 48) {
            resetSelection();
        } else if (selected == null && slot < visible.size()) {
            selected = visible.get(slot);
        } else if (selected != null) {
            Train train = Create.RAILWAYS.trains.get(selected);
            if (choosingOwner && slot < recipients.size()) {
                UUID recipientId = recipients.get(slot).getUUID();
                ServerPlayer recipient = player.serverLevel().getServer().getPlayerList().getPlayer(recipientId);
                if (recipient == null) {
                    player.sendSystemMessage(TrainClaims.message("owner_offline"));
                } else if (TrainClaims.claim(player, recipient, train, true)) {
                    nearby = false;
                    resetSelection();
                }
            } else if (slot == 50 && nearby && !choosingOwner) {
                if (admin) {
                    page = 0;
                    choosingOwner = true;
                } else if (TrainClaims.claim(player, player, train, false)) {
                    nearby = false;
                    resetSelection();
                }
            } else if (slot == 50 && !nearby && !confirmingDelete) {
                confirmingDelete = true;
            } else if (slot == 51 && !nearby && confirmingDelete) {
                if (TrainClaims.delete(player, train, admin)) {
                    resetSelection();
                }
            }
        }
        render(player);
        broadcastFullState();
    }

    private void resetSelection() {
        selected = null;
        confirmingDelete = false;
        choosingOwner = false;
        page = 0;
    }

    private void render(ServerPlayer player) {
        buttons.clearContent();
        visible = List.of();
        recipients = List.of();
        Train train = selected == null ? null : Create.RAILWAYS.trains.get(selected);
        if (selected != null && (train == null || !canPreview(player, train))) {
            resetSelection();
        }
        if (selected == null) {
            renderList(player);
        } else if (choosingOwner) {
            var online = player.serverLevel().getServer().getPlayerList().getPlayers();
            recipients = slice(online);
            for (int slot = 0; slot < recipients.size(); slot++) {
                ServerPlayer recipient = recipients.get(slot);
                put(slot, Items.PLAYER_HEAD, recipient.getDisplayName(),
                    TrainClaims.message("quota", TrainClaims.count(recipient.getUUID()), Config.claimLimit()));
            }
        } else {
            buttons.setItem(13, preview(player, train));
            if (nearby) {
                if (admin) {
                    put(50, Items.PLAYER_HEAD, TrainClaims.message("choose_owner"));
                } else {
                    put(50, Items.GOLD_INGOT, TrainClaims.message("pay"),
                        TrainClaims.message("price", Config.claimCostCount(), TrainClaims.costItem().getDescription()));
                }
            } else {
                put(confirmingDelete ? 51 : 50, Items.BARRIER,
                    TrainClaims.message(confirmingDelete ? "confirm_delete" : "delete"),
                    TrainClaims.message("delete_note"));
            }
        }
        if (selected == null || choosingOwner) {
            put(45, Items.ARROW, TrainClaims.message("previous"));
            put(53, Items.ARROW, TrainClaims.message("next"));
            if (visible.isEmpty() && recipients.isEmpty()) {
                put(22, Items.PAPER, TrainClaims.message("empty"));
            }
        }
        put(46, Items.MINECART, TrainClaims.message(admin ? "all_claims" : "my_claims"));
        put(47, Items.COMPASS, TrainClaims.message("nearby", TrainClaims.RADIUS));
        put(48, Items.CLOCK, TrainClaims.message(selected == null ? "refresh" : "back"));
        put(49, Items.BOOK, TrainClaims.message("quota", TrainClaims.count(player.getUUID()), Config.claimLimit()),
            TrainClaims.message("search", search.isEmpty() ? "—" : search),
            TrainClaims.message(admin ? "admin_search_hint" : "personal_search_hint"));
    }

    private void renderList(ServerPlayer player) {
        List<Train> trains = nearby
            ? TemporaryTrains.locate(player.serverLevel(), player.position(), TrainClaims.RADIUS).stream()
                .map(TemporaryTrains.LocatedTrain::train).toList()
            : Create.RAILWAYS.trains.values().stream()
                .filter(train -> canPreview(player, train))
                .sorted(Comparator.comparing((Train train) -> train.name.getString()).thenComparing(train -> train.id))
                .toList();
        List<Train> current = slice(trains.stream().filter(train -> matches(player, train)).toList());
        visible = current.stream().map(train -> train.id).toList();
        for (int slot = 0; slot < current.size(); slot++) {
            buttons.setItem(slot, preview(player, current.get(slot)));
        }
    }

    private boolean matches(ServerPlayer player, Train train) {
        return search.isEmpty() || train.name.getString().toLowerCase(Locale.ROOT).contains(search)
            || (train.name.getContents() instanceof TranslatableContents name
                && name.getKey().equals("skyrail_on_call.train") && "云轨应召短车".contains(search))
            || train.id.toString().contains(search) || ownerName(player, train).toLowerCase(Locale.ROOT).contains(search);
    }

    private boolean canPreview(ServerPlayer player, Train train) {
        if (nearby) {
            return TrainClaims.isNearbyTemporary(player.serverLevel(), player.position(), train);
        }
        return TemporaryTrains.data(train).skyrail$claimant() != null
            && (admin || TrainClaims.isOwner(train, player.getUUID()));
    }

    private <T> List<T> slice(List<T> entries) {
        page = Math.min(page, Math.max(0, (entries.size() - 1) / PAGE_SIZE));
        int from = page * PAGE_SIZE;
        return List.copyOf(entries.subList(from, Math.min(from + PAGE_SIZE, entries.size())));
    }

    private ItemStack preview(ServerPlayer player, Train train) {
        var location = TrainClaims.location(player, train);
        List<Component> lines = new ArrayList<>();
        lines.add(TrainClaims.message("owner", TemporaryTrains.data(train).skyrail$claimant() == null
            ? TrainClaims.message("unclaimed") : Component.literal(ownerName(player, train))));
        lines.add(location == null ? TrainClaims.message("unknown_location")
            : TrainClaims.message("location", location.dimension().location().toString(), location.pos().toShortString()));
        lines.add(TrainClaims.message("carriages", train.carriages.size()));
        lines.add(TrainClaims.message(TemporaryTrains.hasPassengers(train) ? "has_passengers" : "empty_train"));
        lines.add(Component.literal(train.id.toString()));
        return icon(Items.MINECART, train.name, lines);
    }

    private String ownerName(ServerPlayer player, Train train) {
        UUID owner = TemporaryTrains.data(train).skyrail$claimant();
        if (owner == null) {
            return "";
        }
        var cache = player.serverLevel().getServer().getProfileCache();
        return cache == null ? owner.toString() : cache.get(owner).map(profile -> profile.getName()).orElse(owner.toString());
    }

    private void put(int slot, Item item, Component name, Component... lore) {
        buttons.setItem(slot, icon(item, name, List.of(lore)));
    }

    private static ItemStack icon(Item item, Component name, List<Component> lore) {
        ItemStack stack = new ItemStack(item);
        stack.set(DataComponents.CUSTOM_NAME, name);
        stack.set(DataComponents.LORE, new ItemLore(lore));
        return stack;
    }
}
