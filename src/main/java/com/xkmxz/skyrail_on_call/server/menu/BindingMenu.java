package com.xkmxz.skyrail_on_call.server.menu;

import static com.xkmxz.skyrail_on_call.server.callsign.BindingActions.text;
import static com.xkmxz.skyrail_on_call.server.train.lifecycle.LoadedChunks.hasLoadedChunk;

import com.simibubi.create.content.trains.station.StationBlockEntity;
import com.xkmxz.skyrail_on_call.server.callsign.BindingActions;
import com.xkmxz.skyrail_on_call.server.callsign.CallStopNames;
import com.xkmxz.skyrail_on_call.server.callsign.StationBindings;
import javax.annotation.Nonnull;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;

public final class BindingMenu extends AbstractContainerMenu {
    private final StationBindings.Link link;
    private final BlockPos clicked;
    public final BlockPos sign;
    public final BlockPos platform;
    public final Component signName;
    public final Component platformName;
    public final boolean restoresTrack;

    public static void open(ServerPlayer player, BlockPos clicked, StationBindings.Link link) {
        var level = player.serverLevel();
        if (!hasLoadedChunk(level, link.platform()) || !hasLoadedChunk(level, link.sign())
            || !(level.getBlockEntity(link.platform()) instanceof StationBlockEntity station)) {
            player.displayClientMessage(text("invalid"), true);
            return;
        }
        var target = station.getStation();
        var key = StationBindings.get(level).nameKey(link.sign(), link.track());
        var assigned = CallStopNames.assignedName(level, key);
        Component signName = assigned == null ? text("sign") : assigned.component(player.registryAccess());
        Component platformName = target == null || !target.id.equals(link.id())
            ? text("invalid") : Component.literal(target.name);
        boolean restores = link.original() != null;
        player.openMenu(new SimpleMenuProvider((id, inv, viewer) -> new BindingMenu(id, link, clicked,
            link.sign(), link.platform(), signName, platformName, restores), text("title")), buffer -> {
                buffer.writeBlockPos(link.sign());
                buffer.writeBlockPos(link.platform());
                ComponentSerialization.STREAM_CODEC.encode(buffer, signName);
                ComponentSerialization.STREAM_CODEC.encode(buffer, platformName);
                buffer.writeBoolean(restores);
            });
    }

    public BindingMenu(int id, @SuppressWarnings("unused") Inventory inventory,
                       RegistryFriendlyByteBuf buffer) {
        this(id, null, null, buffer.readBlockPos(), buffer.readBlockPos(),
            ComponentSerialization.STREAM_CODEC.decode(buffer), ComponentSerialization.STREAM_CODEC.decode(buffer),
            buffer.readBoolean());
    }

    private BindingMenu(int id, StationBindings.Link link, BlockPos clicked, BlockPos sign, BlockPos platform,
                        Component signName, Component platformName, boolean restoresTrack) {
        super(ClaimMenuTypes.BINDING.get(), id);
        this.link = link;
        this.clicked = clicked;
        this.sign = sign;
        this.platform = platform;
        this.signName = signName;
        this.platformName = platformName;
        this.restoresTrack = restoresTrack;
    }

    @Override
    public boolean stillValid(@Nonnull Player player) {
        return !(player instanceof ServerPlayer server) || link != null && server.canInteractWithBlock(clicked, 0)
            && StationBindings.get(server.serverLevel()).at(clicked) == link;
    }

    @Override
    public boolean clickMenuButton(@Nonnull Player player, int button) {
        if (button != 0 || !(player instanceof ServerPlayer server) || !stillValid(server)) return false;
        String result = BindingActions.unlink(server, link);
        server.closeContainer();
        server.displayClientMessage(text(result), true);
        return true;
    }

    @Override
    public @Nonnull ItemStack quickMoveStack(@Nonnull Player player, int index) {
        return ItemStack.EMPTY;
    }
}
