package com.xkmxz.skyrail_on_call.server.menu;

import com.xkmxz.skyrail_on_call.server.network.SnapshotPolicy;
import com.xkmxz.skyrail_on_call.server.network.NetworkGateway;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainRuntime;
import static com.xkmxz.skyrail_on_call.server.train.lifecycle.LoadedChunks.hasLoadedChunk;

import com.xkmxz.skyrail_on_call.block.entity.TrainEditorEntity;
import com.xkmxz.skyrail_on_call.item.TrainExpansionToolItem;
import com.xkmxz.skyrail_on_call.server.train.lifecycle.TrainEditing;
import java.util.Objects;
import java.util.UUID;
import javax.annotation.Nonnull;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;

public final class TrainEditorMenu extends AbstractContainerMenu {
    public static final int DISASSEMBLE = 0, REASSEMBLE = 1, CONFIRM = 2, CLEAR = 3, REFRESH = 4;
    private final TrainEditorEntity editor;
    private CompoundTag snapshot;
    private TrainEditing.Result feedback;
    private UUID observedSession;
    private int ticks;
    private int replies;
    private ServerPlayer viewer;

    public static void open(ServerPlayer player, TrainEditorEntity editor) {
        if (player.isSpectator() || !player.canInteractWithBlock(editor.getBlockPos(), 0)) return;
        player.openMenu(new SimpleMenuProvider((id, inventory, viewer) -> {
            var menu = new TrainEditorMenu(id, editor, new CompoundTag());
            menu.viewer = player;
            return menu;
        }, title()), buffer -> {});
    }

    private static Component title() {
        return Component.translatable("block.skyrail_on_call.train_editor");
    }

    public TrainEditorMenu(int id, @SuppressWarnings("unused") Inventory inventory,
                           @SuppressWarnings("unused") RegistryFriendlyByteBuf buffer) {
        this(id, null, new CompoundTag());
    }

    private TrainEditorMenu(int id, TrainEditorEntity editor, CompoundTag snapshot) {
        super(ClaimMenuTypes.TRAIN_EDITOR.get(), id);
        this.editor = editor;
        this.snapshot = snapshot;
        this.observedSession = sessionId(snapshot);
    }

    public CompoundTag snapshot() {
        return snapshot;
    }

    public int replies() {
        return replies;
    }

    void acknowledge(int sequence) {
        if (editor == null && sequence == replies + 1) replies = sequence;
    }

    void receive(CompoundTag data, boolean reply) {
        if (editor != null) return;
        snapshot = data;
        if (reply) replies++;
    }

    public static UUID sessionId(CompoundTag data) {
        return data.hasUUID("Session") ? data.getUUID("Session") : null;
    }

    @Override
    @SuppressWarnings("resource")
    public boolean stillValid(@Nonnull Player player) {
        return editor == null || !player.isSpectator() && editor.getLevel() == player.level()
            && hasLoadedChunk(player.level(), editor.getBlockPos())
            && player.level().getBlockEntity(editor.getBlockPos()) == editor
            && player.canInteractWithBlock(editor.getBlockPos(), 0);
    }

    @Override
    public void broadcastChanges() {
        super.broadcastChanges();
        if (ticks++ % 10 == 0 && viewer != null && stillValid(viewer)) sync(viewer, false);
    }

    void act(ServerPlayer player, TrainEditorPayload.Action action) {
        if (editor == null || !stillValid(player)) return;
        var active = editor.session();
        UUID session = active != null && active.hasUUID("BlockOwnership") ? active.getUUID("BlockOwnership") : null;
        if (action.kind() == REFRESH) {
            feedback = null;
        } else if (editor.active() != action.editing() || !Objects.equals(session, action.session())) {
            feedback = failure("changed");
        } else {
            var pending = TrainExpansionToolItem.pending(player, editor);
            feedback = switch (action.kind()) {
                case DISASSEMBLE -> TrainEditing.use(player.serverLevel(), player, editor, action.train(), false);
                case REASSEMBLE -> pending == null
                    ? TrainEditing.use(player.serverLevel(), player, editor, null, true) : failure("pending");
                case CONFIRM, CLEAR -> pending != null && action.selectionCarriage() == pending.carriage()
                    && action.selectionCount() == pending.count() && action.first() == pending.first()
                    && action.second() == pending.second()
                    ? pending.apply(player, editor, action.kind() == CLEAR) : failure("selection_changed");
                default -> failure("changed");
            };
        }
        sync(player, true);
    }

    private static TrainEditing.Result failure(String key) {
        return new TrainEditing.Result(Component.translatable("skyrail_on_call.train_editor.gui." + key), true, null);
    }

    private void sync(ServerPlayer player, boolean reply) {
        var next = snapshot(player, editor);
        var session = sessionId(next);
        if (!reply && (!Objects.equals(session, observedSession)
            || next.getBoolean("Editing") != snapshot.getBoolean("Editing"))) feedback = null;
        observedSession = session;
        if (feedback != null) {
            putText(next, "Feedback", feedback.message(), player);
            next.putBoolean("Failed", feedback.failed());
            if (feedback.position() != null) next.putLong("Blocked", feedback.position().asLong());
            next.putInt("BlockedCarriage", feedback.carriage());
        }
        // 完整回执和轻量回执共用菜单内的计数，周期同步不占用序号。
        if (reply) replies++;
        var mode = SnapshotPolicy.editor(TrainRuntime.session(player), next.equals(snapshot), reply);
        if (mode == SnapshotPolicy.Menu.SKIP) return;
        if (mode == SnapshotPolicy.Menu.ACK) {
            NetworkGateway.send(player, new TrainEditorPayload.Ack(containerId, replies));
            return;
        }
        snapshot = next;
        NetworkGateway.send(player, new TrainEditorPayload.State(containerId, reply, next));
    }

    private static CompoundTag snapshot(ServerPlayer player, TrainEditorEntity editor) {
        var data = new CompoundTag();
        var session = editor.session();
        data.putBoolean("Editing", session != null);
        data.putBoolean("Ready", true);
        if (session != null) {
            data.putBoolean("Allowed", player.hasPermissions(2) || session.hasUUID("Editor")
                && player.getUUID().equals(session.getUUID("Editor")));
            if (session.hasUUID("BlockOwnership")) data.putUUID("Session", session.getUUID("BlockOwnership"));
            data.putString("Name", session.getCompound("Train").getString("Name"));
            var carriages = new ListTag();
            for (Tag entry : session.getList("Areas", Tag.TAG_COMPOUND)) {
                var item = new CompoundTag();
                item.putInt("Added", ((CompoundTag) entry).getLongArray("AddedBlocks").length);
                carriages.add(item);
            }
            data.put("Carriages", carriages);
            var pending = TrainExpansionToolItem.pending(player, editor);
            if (pending != null) {
                data.putInt("PendingCarriage", pending.carriage());
                data.putInt("PendingCount", pending.count());
                data.putLong("First", pending.first());
                data.putLong("Second", pending.second());
            }
        } else {
            var candidates = new ListTag();
            for (var candidate : TrainEditing.candidates(player.serverLevel(), player, editor.getBlockPos())) {
                var item = new CompoundTag();
                item.putUUID("Id", candidate.id());
                putText(item, "Name", candidate.name(), player);
                item.putInt("Carriages", candidate.carriages());
                item.putLong("Position", candidate.position().asLong());
                if (candidate.reason() != null) putText(item, "Reason", candidate.reason(), player);
                candidates.add(item);
            }
            data.put("Candidates", candidates);
        }
        return data;
    }

    private static void putText(CompoundTag data, String key, Component text, Player player) {
        data.putString(key, Component.Serializer.toJson(text, player.registryAccess()));
    }

    @Override
    @Nonnull
    public ItemStack quickMoveStack(@Nonnull Player player, int index) {
        return ItemStack.EMPTY;
    }
}

