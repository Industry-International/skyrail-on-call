package com.xkmxz.skyrail_on_call.server.menu;

import com.mojang.logging.LogUtils;
import com.simibubi.create.Create;
import com.simibubi.create.content.trains.entity.Train;
import com.xkmxz.skyrail_on_call.server.train.capture.TrainCapture;
import com.xkmxz.skyrail_on_call.train.template.CapturedTemplates;
import com.xkmxz.skyrail_on_call.train.template.StylePackDraft;
import com.xkmxz.skyrail_on_call.train.template.TemplateValidationException;
import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.util.ArrayList;
import java.util.List;
import javax.annotation.Nonnull;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import org.slf4j.Logger;

public final class TrainCaptureMenu extends AbstractContainerMenu {
    private static final Logger LOGGER = LogUtils.getLogger();
    private final List<Train> trains;
    private final List<Component> options;
    private final List<TrainCapture.Part> snapshot;
    private final List<Component> results;
    private final int selected;
    private final int count;
    private final boolean ready;

    public static void open(ServerPlayer player, List<Train> trains, int selected) {
        var options = trains.stream().map(train -> TrainCapture.label("candidate", train.name.copy(),
            train.carriages.size())).toList();
        Train train = selected < 0 ? null : trains.get(selected);
        var parts = train == null ? List.<TrainCapture.Part>of() : TrainCapture.snapshot(player.serverLevel(), train);
        var results = parts.stream().map(TrainCapture.Part::result).toList();
        int count = train == null ? 0 : train.carriages.size();
        boolean ready = !parts.isEmpty() && parts.stream().allMatch(part -> part.blueprint() != null);
        player.openMenu(new SimpleMenuProvider((id, inventory, viewer) ->
            new TrainCaptureMenu(id, trains, options, parts, results, selected, count, ready),
            TrainCapture.label("title")), buffer -> {
                buffer.writeVarInt(selected);
                buffer.writeVarInt(count);
                buffer.writeBoolean(ready);
                writeComponents(buffer, options);
                writeComponents(buffer, results);
            });
    }

    private static void writeComponents(RegistryFriendlyByteBuf buffer, List<Component> values) {
        buffer.writeVarInt(values.size());
        values.forEach(value -> ComponentSerialization.STREAM_CODEC.encode(buffer, value));
    }

    private static List<Component> readComponents(RegistryFriendlyByteBuf buffer, int max) {
        int count = buffer.readVarInt();
        if (count < 0 || count > max) throw new IllegalArgumentException("Invalid capture menu list length");
        var values = new ArrayList<Component>(count);
        for (int index = 0; index < count; index++) values.add(ComponentSerialization.STREAM_CODEC.decode(buffer));
        return List.copyOf(values);
    }

    public TrainCaptureMenu(int id, Inventory inventory, RegistryFriendlyByteBuf buffer) {
        super(ClaimMenuTypes.TRAIN_CAPTURE.get(), id);
        selected = buffer.readVarInt();
        count = buffer.readVarInt();
        ready = buffer.readBoolean();
        options = readComponents(buffer, TrainCapture.MAX_CANDIDATES);
        results = readComponents(buffer, StylePackDraft.MAX_CARRIAGES);
        trains = List.of();
        snapshot = List.of();
    }

    private TrainCaptureMenu(int id, List<Train> trains, List<Component> options, List<TrainCapture.Part> snapshot,
                             List<Component> results, int selected, int count, boolean ready) {
        super(ClaimMenuTypes.TRAIN_CAPTURE.get(), id);
        this.trains = trains;
        this.options = options;
        this.snapshot = snapshot;
        this.results = results;
        this.selected = selected;
        this.count = count;
        this.ready = ready;
    }

    public List<Component> options() { return options; }
    public List<Component> results() { return results; }
    public int selected() { return selected; }
    public int count() { return count; }
    public boolean ready() { return ready; }

    void select(ServerPlayer player, int index) {
        if (!stillValid(player) || index < 0 || index >= trains.size()) return;
        Train train = trains.get(index);
        if (Create.RAILWAYS.trains.get(train.id) == train) open(player, trains, index);
        else player.sendSystemMessage(TrainCapture.label("train_gone"));
    }

    void save(ServerPlayer player, String id, String pack) {
        if (!stillValid(player) || !ready || snapshot.isEmpty() || !pack.isEmpty()) return;
        if (count == 1) {
            saveSchematic(player, id);
            return;
        }
        if (!StylePackDraft.validId(id)) {
            player.sendSystemMessage(TrainCapture.label("invalid_id"));
            return;
        }
        try {
            var train = trains.get(selected);
            String saved = CapturedTemplates.save(id, train.name.getString(),
                snapshot.stream().map(TrainCapture.Part::blueprint).toList());
            player.closeContainer();
            player.sendSystemMessage(TrainCapture.label("saved", saved));
            player.sendSystemMessage(TrainCapture.label("try_series").copy().withStyle(style -> style.withClickEvent(
                new net.minecraft.network.chat.ClickEvent(net.minecraft.network.chat.ClickEvent.Action.SUGGEST_COMMAND,
                    "/skyrail spawn pack temporary " + id))));
            player.sendSystemMessage(TrainCapture.label("transfer_series").copy().withStyle(style -> style.withClickEvent(
                new net.minecraft.network.chat.ClickEvent(net.minecraft.network.chat.ClickEvent.Action.SUGGEST_COMMAND,
                    "/skyrail template temporary export " + id + " "))));
            player.sendSystemMessage(TrainCapture.label("append_series").copy().withStyle(style -> style.withClickEvent(
                new net.minecraft.network.chat.ClickEvent(net.minecraft.network.chat.ClickEvent.Action.SUGGEST_COMMAND,
                    "/skyrail template temporary append " + id + " "))));
        } catch (FileAlreadyExistsException exists) {
            player.sendSystemMessage(TrainCapture.label("exists", id));
        } catch (TemplateValidationException invalid) {
            player.sendSystemMessage(invalid.reason());
        } catch (IOException | RuntimeException failure) {
            LOGGER.warn("Could not save captured train {}", id, failure);
            player.sendSystemMessage(TrainCapture.label("save_failed"));
        }
    }

    private void saveSchematic(ServerPlayer player, String name) {
        String filename = CapturedTemplates.schematicFilename(name);
        if (filename == null) {
            player.sendSystemMessage(TrainCapture.label("invalid_schematic_name"));
            return;
        }
        try {
            CapturedTemplates.saveSchematic(filename, snapshot.getFirst().blueprint());
            player.closeContainer();
            player.sendSystemMessage(TrainCapture.label("schematic_saved", filename));
        } catch (FileAlreadyExistsException exists) {
            player.sendSystemMessage(TrainCapture.label("schematic_exists", filename));
        } catch (IOException | RuntimeException failure) {
            LOGGER.warn("Could not save captured schematic {}", filename, failure);
            player.sendSystemMessage(TrainCapture.label("save_failed"));
        }
    }

    @Override
    public boolean stillValid(@Nonnull Player player) {
        return !(player instanceof ServerPlayer serverPlayer) || TrainCapture.allowed(serverPlayer);
    }

    @Override
    @Nonnull
    public ItemStack quickMoveStack(@Nonnull Player player, int slot) {
        return ItemStack.EMPTY;
    }
}
