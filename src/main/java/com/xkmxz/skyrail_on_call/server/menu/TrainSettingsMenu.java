package com.xkmxz.skyrail_on_call.server.menu;

import com.simibubi.create.Create;
import com.simibubi.create.content.trains.entity.Train;
import com.xkmxz.skyrail_on_call.server.train.journey.StationStops;
import com.xkmxz.skyrail_on_call.server.train.lifecycle.TemporaryTrains;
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

    public static void open(ServerPlayer player, Train train) {
        if (!StationStops.canConfigure(player, train)) {
            return;
        }
        UUID claimant = TemporaryTrains.data(train).skyrail$claimant();
        int seconds = StationStops.seconds(train);
        boolean skip = StationStops.skips(train);
        player.openMenu(new SimpleMenuProvider((id, inventory, viewer) ->
            new TrainSettingsMenu(id, train, claimant, claimant != null, seconds, skip), train.name), buffer -> {
                buffer.writeBoolean(claimant != null);
                buffer.writeVarInt(seconds);
                buffer.writeBoolean(skip);
            });
    }

    public TrainSettingsMenu(int id, Inventory inventory, RegistryFriendlyByteBuf buffer) {
        this(id, null, null, buffer.readBoolean(), buffer.readVarInt(), buffer.readBoolean());
    }

    private TrainSettingsMenu(int id, Train train, UUID claimant, boolean claimed, int seconds, boolean skip) {
        super(ClaimMenuTypes.TRAIN_SETTINGS.get(), id);
        this.train = train;
        this.claimant = claimant;
        this.claimed = claimed;
        this.seconds = seconds;
        this.skip = skip;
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

    void apply(ServerPlayer player, int seconds, boolean skip) {
        if (stillValid(player) && train != null) {
            StationStops.configure(player, train, seconds, skip);
            player.closeContainer();
        }
    }

    @Override
    public boolean stillValid(@Nonnull Player player) {
        return !(player instanceof ServerPlayer serverPlayer) || train != null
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
