package com.xkmxz.skyrail_on_call.server.menu;

import com.simibubi.create.Create;
import com.simibubi.create.content.trains.entity.Train;
import com.xkmxz.skyrail_on_call.config.Config;
import com.xkmxz.skyrail_on_call.server.train.claim.TrainClaims;
import com.xkmxz.skyrail_on_call.train.state.ClaimCost;
import java.util.UUID;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

public final class ClaimPaymentMenu extends AbstractContainerMenu {
    public static final int CONFIRM = 0;
    public static final int ADMIN = 1;
    public static final int WIDTH = 300;
    private static final int COLUMNS = 9;
    private static final int PAYMENT_TOP = 62;
    private final SimpleContainer payment;
    private final Item costItem;
    private final int cost;
    private final boolean admin;
    private final long usedClaims;
    private final int claimLimit;
    @Nullable
    private final UUID trainId;

    public static int open(ServerPlayer player, Train train) {
        if (!TrainClaims.isNearbyTemporary(player.serverLevel(), player.position(), train)) {
            return 0;
        }
        ClaimCost price = TrainClaims.costFor(train);
        Item item = price.item();
        int count = price.count();
        boolean admin = player.hasPermissions(2);
        long usedClaims = TrainClaims.count(player.getUUID());
        int claimLimit = Config.claimLimit();
        return player.openMenu(new SimpleMenuProvider(
            (id, inventory, viewer) -> new ClaimPaymentMenu(id, inventory, item, count, admin, usedClaims, claimLimit, train.id),
            train.name), buffer -> {
                buffer.writeVarInt(BuiltInRegistries.ITEM.getId(item));
                buffer.writeVarInt(count);
                buffer.writeBoolean(admin);
                buffer.writeVarLong(usedClaims);
                buffer.writeVarInt(claimLimit);
            }).isPresent() ? 1 : 0;
    }

    public ClaimPaymentMenu(int id, Inventory inventory, RegistryFriendlyByteBuf buffer) {
        this(id, inventory, BuiltInRegistries.ITEM.byId(buffer.readVarInt()), buffer.readVarInt(),
            buffer.readBoolean(), buffer.readVarLong(), buffer.readVarInt(), null);
    }

    private ClaimPaymentMenu(int id, Inventory inventory, Item item, int cost, boolean admin, long usedClaims,
                             int claimLimit, @Nullable UUID trainId) {
        super(ClaimMenuTypes.PAYMENT.get(), id);
        this.costItem = item;
        this.cost = cost;
        this.admin = admin;
        this.usedClaims = usedClaims;
        this.claimLimit = claimLimit;
        this.trainId = trainId;
        int stackSize = Math.max(1, item.getDefaultMaxStackSize());
        int slotsNeeded = Math.min(ClaimCost.MAX_PAYMENT_SLOTS, (cost - 1) / stackSize + 1);
        payment = new SimpleContainer(slotsNeeded);
        for (int index = 0; index < slotsNeeded; index++) {
            int column = index % COLUMNS;
            int row = index / COLUMNS;
            int inRow = Math.min(COLUMNS, slotsNeeded - row * COLUMNS);
            addSlot(new Slot(payment, index, 162 - inRow * (WIDTH - 176) / 2 + 8 + column * 18, PAYMENT_TOP + row * 18) {
                @Override
                public boolean mayPlace(@Nonnull ItemStack stack) {
                    return costItem != Items.AIR && stack.is(costItem);
                }
            });
        }
        for (int index = 0; index < 36; index++) {
            int column = index % COLUMNS;
            int row = index / COLUMNS;
            int inventoryIndex = index < 27 ? index + 9 : index - 27;
            addSlot(new Slot(inventory, inventoryIndex, (WIDTH - 176) / 2 + 8 + column * 18,
                inventoryTop() + row * 18 + (index < 27 ? 0 : 4)));
        }
    }

    public int paymentSlots() {
        return payment.getContainerSize();
    }

    public int actionTop() {
        return Math.max(97, PAYMENT_TOP + ((paymentSlots() - 1) / COLUMNS + 1) * 18 + 5);
    }

    public int inventoryTop() {
        return actionTop() + 34;
    }

    public boolean showsAdmin() {
        return admin;
    }

    public Item costItem() {
        return costItem;
    }

    public int cost() {
        return cost;
    }

    public long usedClaims() { return usedClaims; }

    public int claimLimit() { return claimLimit; }

    public int submitted() {
        return payment.countItem(costItem);
    }

    @Override
    public boolean stillValid(@Nonnull Player player) {
        return player.isAlive() && (!(player instanceof ServerPlayer serverPlayer)
            || TrainClaims.isNearbyTemporary(serverPlayer.serverLevel(), player.position(),
                Create.RAILWAYS.trains.get(trainId)));
    }

    @Override
    public boolean clickMenuButton(@Nonnull Player viewer, int button) {
        if (!(viewer instanceof ServerPlayer player) || !stillValid(player)) {
            return false;
        }
        if (button == ADMIN && admin && player.hasPermissions(2)) {
            return ClaimMenu.open(player, true, "") != 0;
        }
        if (button == CONFIRM && TrainClaims.payAndClaim(player, Create.RAILWAYS.trains.get(trainId), payment,
            new ClaimCost(costItem, cost))) {
            player.closeContainer();
            return true;
        }
        return false;
    }

    @Override
    @Nonnull
    public ItemStack quickMoveStack(@Nonnull Player player, int index) {
        if (index < 0 || index >= slots.size()) {
            return ItemStack.EMPTY;
        }
        Slot source = getSlot(index);
        ItemStack stack = source.getItem();
        if (stack.isEmpty()) {
            return ItemStack.EMPTY;
        }
        ItemStack original = stack.copy();
        boolean moved = index < paymentSlots()
            ? moveItemStackTo(stack, paymentSlots(), slots.size(), true)
            : moveItemStackTo(stack, 0, paymentSlots(), false);
        if (!moved) {
            return ItemStack.EMPTY;
        }
        if (stack.isEmpty()) {
            source.setByPlayer(ItemStack.EMPTY);
        } else {
            source.setChanged();
        }
        source.onTake(player, stack);
        return original;
    }

    @Override
    public void removed(@Nonnull Player player) {
        super.removed(player);
        if (player instanceof ServerPlayer) {
            clearContainer(player, payment);
        }
    }
}
