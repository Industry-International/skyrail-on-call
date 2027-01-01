package com.xkmxz.skyrail_on_call.server.menu;

import com.simibubi.create.Create;
import com.simibubi.create.content.trains.entity.Train;
import com.xkmxz.skyrail_on_call.server.train.journey.StationStops;
import com.xkmxz.skyrail_on_call.server.train.lifecycle.TemporaryTrains;
import com.xkmxz.skyrail_on_call.server.train.physics.PhysicsDriving;
import java.util.Objects;
import java.util.UUID;
import javax.annotation.Nonnull;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;

public final class TrainSettingsMenu extends AbstractContainerMenu {
    private final Train train;
    private final UUID claimant;
    private final boolean claimed;
    private final int seconds;
    private final boolean skip;
    private final boolean reverse;
    private final int physicsSession;

    public static void open(ServerPlayer player, Train train) {
        if (!StationStops.canConfigure(player, train)) {
            return;
        }
        UUID claimant = TemporaryTrains.data(train).skyrail$claimant();
        int seconds = StationStops.seconds(train);
        boolean skip = StationStops.skips(train);
        boolean reverse = StationStops.reverses(train);
        player.openMenu(new SimpleMenuProvider((id, inventory, viewer) ->
            new TrainSettingsMenu(id, train, claimant, claimant != null, seconds, skip, reverse, 0), train.name), buffer -> {
                buffer.writeBoolean(claimant != null);
                buffer.writeVarInt(seconds);
                buffer.writeBoolean(skip);
                buffer.writeBoolean(reverse);
                buffer.writeVarInt(0);
            });
    }

    public static void openPhysics(ServerPlayer player, int session, int seconds, boolean skip, boolean reverse) {
        player.openMenu(new SimpleMenuProvider((id, inventory, viewer) ->
            new TrainSettingsMenu(id, null, null, false, seconds, skip, reverse, session),
            net.minecraft.network.chat.Component.translatable("block.skyrail_on_call.simurail_driver_console")), buffer -> {
                buffer.writeBoolean(false);
                buffer.writeVarInt(seconds);
                buffer.writeBoolean(skip);
                buffer.writeBoolean(reverse);
                buffer.writeVarInt(session);
            });
    }

    public TrainSettingsMenu(int id, @SuppressWarnings("unused") Inventory inventory,
                             RegistryFriendlyByteBuf buffer) {
        this(id, null, null, buffer.readBoolean(), buffer.readVarInt(), buffer.readBoolean(), buffer.readBoolean(),
            buffer.readVarInt());
    }

    private TrainSettingsMenu(int id, Train train, UUID claimant, boolean claimed, int seconds, boolean skip,
                              boolean reverse, int physicsSession) {
        super(ClaimMenuTypes.TRAIN_SETTINGS.get(), id);
        this.train = train;
        this.claimant = claimant;
        this.claimed = claimed;
        this.seconds = seconds;
        this.skip = skip;
        this.reverse = reverse;
        this.physicsSession = physicsSession;
    }

    public boolean hasNavigation() {
        return physicsSession == 0;
    }

    public boolean claimed() {
        return claimed;
    }

    public int seconds() {
        return seconds;
    }

    public boolean skip() {
        return skip;
    }

    public boolean reverse() {
        return reverse;
    }

    void apply(ServerPlayer player, int seconds, boolean skip, boolean reverse) {
        if (stillValid(player) && (physicsSession == 0 ? StationStops.configure(player, train, seconds, skip, reverse)
            : PhysicsDriving.configure(player, physicsSession, seconds, skip, reverse))) {
            player.closeContainer();
        }
    }

    @Override
    public boolean clickMenuButton(@Nonnull Player player, int action) {
        return hasNavigation() && action == 0 && player instanceof ServerPlayer server && stillValid(server)
            && NavigationMenu.open(server, NavigationMenu.Mode.ONBOARD, null, train);
    }

    @Override
    public boolean stillValid(@Nonnull Player player) {
        if (!(player instanceof ServerPlayer serverPlayer)) return true;
        if (physicsSession != 0) return PhysicsDriving.canConfigure(serverPlayer, physicsSession);
        return train != null
            && Create.RAILWAYS.trains.get(train.id) == train
            && Objects.equals(claimant, TemporaryTrains.data(train).skyrail$claimant())
            && StationStops.canConfigure(serverPlayer, train);
    }

    @Override
    @Nonnull
    public ItemStack quickMoveStack(@Nonnull Player player, int slot) {
        return ItemStack.EMPTY;
    }
}
