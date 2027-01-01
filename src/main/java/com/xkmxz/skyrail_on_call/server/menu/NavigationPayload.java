package com.xkmxz.skyrail_on_call.server.menu;

import com.xkmxz.skyrail_on_call.Skyrail_on_call;
import com.xkmxz.skyrail_on_call.server.train.runtime.NetworkTraffic.Channel;
import java.util.Objects;
import javax.annotation.Nonnull;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.Tag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.PacketDistributor;

public final class NavigationPayload {
    public record Request(int menu, NavigationMenu.Action action, CompoundTag data) implements CustomPacketPayload {
        private static final Type<Request> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Skyrail_on_call.ID, "nav_request"));
        private static final StreamCodec<RegistryFriendlyByteBuf, Request> CODEC = StreamCodec.of(
            (buffer, value) -> {
                buffer.writeVarInt(value.menu);
                buffer.writeEnum(value.action);
                buffer.writeNbt(value.data);
            },
            buffer -> new Request(buffer.readVarInt(), buffer.readEnum(NavigationMenu.Action.class),
                Objects.requireNonNull(buffer.readNbt())));

        @Override @Nonnull public Type<Request> type() { return TYPE; }
    }

    public record State(int menu, CompoundTag data) implements CustomPacketPayload {
        private static final Type<State> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Skyrail_on_call.ID, "nav_state"));
        private static final StreamCodec<RegistryFriendlyByteBuf, State> CODEC = StreamCodec.of(
            (buffer, value) -> {
                buffer.writeVarInt(value.menu);
                buffer.writeNbt(value.data);
            },
            buffer -> new State(buffer.readVarInt(), Objects.requireNonNull(buffer.readNbt())));

        @Override @Nonnull public Type<State> type() { return TYPE; }
    }

    record Delta(int menu, CompoundTag changes, ListTag removed) implements CustomPacketPayload {
        private static final Type<Delta> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Skyrail_on_call.ID, "nav_delta"));
        private static final StreamCodec<RegistryFriendlyByteBuf, Delta> CODEC = StreamCodec.of(
            (buffer, value) -> {
                buffer.writeVarInt(value.menu);
                buffer.writeNbt(value.changes);
                buffer.writeNbt(value.removed);
            },
            buffer -> new Delta(buffer.readVarInt(), Objects.requireNonNull(buffer.readNbt()),
                (ListTag) Objects.requireNonNull(buffer.readNbt(NbtAccounter.create(65536)))));

        @Override @Nonnull public Type<Delta> type() { return TYPE; }

        static Delta between(int menu, CompoundTag previous, CompoundTag next) {
            var changes = new CompoundTag();
            var removed = new ListTag();
            for (var key : next.getAllKeys()) {
                var value = Objects.requireNonNull(next.get(key));
                if (!Objects.equals(value, previous.get(key))) changes.put(key, value);
            }
            for (var key : previous.getAllKeys()) {
                if (!next.contains(key)) removed.add(StringTag.valueOf(key));
            }
            return new Delta(menu, changes, removed);
        }

        CompoundTag apply(CompoundTag previous) {
            var next = new CompoundTag();
            for (var key : previous.getAllKeys()) next.put(key, Objects.requireNonNull(previous.get(key)));
            for (var key : removed) next.remove(key.getAsString());
            for (var key : changes.getAllKeys()) next.put(key, Objects.requireNonNull(changes.get(key)));
            return next;
        }
    }

    record Patch(int base, Delta delta) implements CustomPacketPayload {
        private static final Type<Patch> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Skyrail_on_call.ID, "nav_patch"));
        private static final StreamCodec<RegistryFriendlyByteBuf, Patch> CODEC = StreamCodec.of(
            (buffer, value) -> {
                buffer.writeVarInt(value.base);
                Delta.CODEC.encode(buffer, value.delta);
            },
            buffer -> new Patch(buffer.readVarInt(), Delta.CODEC.decode(buffer)));

        @Override @Nonnull public Type<Patch> type() { return TYPE; }
    }

    private record Resync(int menu) implements CustomPacketPayload {
        private static final Type<Resync> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Skyrail_on_call.ID, "nav_resync"));
        private static final StreamCodec<RegistryFriendlyByteBuf, Resync> CODEC = StreamCodec.of(
            (buffer, value) -> buffer.writeVarInt(value.menu), buffer -> new Resync(buffer.readVarInt()));

        @Override @Nonnull public Type<Resync> type() { return TYPE; }
    }

    // 完整快照重置为第 0 版。路线几何和列表共享版本，避免跨版本拼接地图。
    static int send(ServerPlayer player, int menu, int revision, CompoundTag previous, CompoundTag next) {
        if (revision >= 0 && revision < Integer.MAX_VALUE && !previous.isEmpty()) {
            if (player.connection.hasChannel(Patch.TYPE) && player.connection.hasChannel(Resync.TYPE)) {
                Delta delta = Delta.between(menu, previous, next);
                int saved = NavigationRows.compact(previous, delta.changes);
                if (smaller(delta, next, saved)) {
                    PacketDistributor.sendToPlayer(player, new Patch(revision, delta));
                    return revision + 1;
                }
            } else if (player.connection.hasChannel(Delta.TYPE)) {
                PacketDistributor.sendToPlayer(player, Delta.between(menu, previous, next));
                return 0;
            }
        }
        PacketDistributor.sendToPlayer(player, new State(menu, next));
        return 0;
    }

    private static boolean smaller(Delta delta, CompoundTag next, int saved) {
        // 只算节省的下界，无需再次编码整张地图。菜单键均为 ASCII。
        int overhead = 11 - saved; // 版本 VarInt 最多 5 B，删除列表头 6 B
        for (Tag removed : delta.removed) overhead += 2 + removed.getAsString().length();
        for (String key : next.getAllKeys()) {
            if (overhead < 0) break;
            if (delta.changes.contains(key)) continue;
            overhead -= 4 + key.length();
            if (next.contains(key, Tag.TAG_LONG_ARRAY)) overhead -= 8 * next.getLongArray(key).length;
            if (next.contains(key, Tag.TAG_LIST)) overhead -= next.getList(key, Tag.TAG_COMPOUND).size();
        }
        return overhead < 0;
    }

    public static void register(RegisterPayloadHandlersEvent event) {
        var registrar = event.registrar("1");
        registrar.playToServer(Request.TYPE, Channel.NAV_REQUEST.measure(Request.CODEC), (packet, context) -> {
            if (context.player() instanceof ServerPlayer player && player.containerMenu instanceof NavigationMenu menu
                && menu.containerId == packet.menu) menu.act(player, packet);
        });
        registrar.playToClient(State.TYPE, Channel.NAV_STATE.measure(State.CODEC), (packet, context) -> {
            if (context.player().containerMenu instanceof NavigationMenu menu && menu.containerId == packet.menu) {
                menu.receive(packet.data);
            }
        });
        var optional = registrar.optional();
        optional.playToServer(Resync.TYPE, Channel.NAV_REQUEST.measure(Resync.CODEC), (packet, context) -> {
            if (context.player() instanceof ServerPlayer player && player.containerMenu instanceof NavigationMenu menu
                && menu.containerId == packet.menu && menu.stillValid(player)) menu.requestSnapshot();
        });
        optional.playToClient(Patch.TYPE, Channel.NAV_DELTA.measure(Patch.CODEC), (packet, context) -> {
            if (context.player().containerMenu instanceof NavigationMenu menu && menu.containerId == packet.delta.menu
                && menu.needsResync(packet)) {
                PacketDistributor.sendToServer(new Resync(menu.containerId));
            }
        });
        optional.playToClient(Delta.TYPE, Channel.NAV_DELTA.measure(Delta.CODEC), (packet, context) -> {
            if (context.player().containerMenu instanceof NavigationMenu menu && menu.containerId == packet.menu) {
                menu.receive(packet.apply(menu.snapshot()));
            }
        });
    }

    private NavigationPayload() {}
}
