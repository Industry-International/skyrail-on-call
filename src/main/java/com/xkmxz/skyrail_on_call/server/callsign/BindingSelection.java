package com.xkmxz.skyrail_on_call.server.callsign;

import com.xkmxz.skyrail_on_call.network.NetworkProtocol;
import com.xkmxz.skyrail_on_call.network.NetworkRegistry;
import java.lang.ref.WeakReference;
import javax.annotation.Nonnull;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.world.entity.player.Player;

/** 仅用于本地高亮。服务端独立保存并校验玩家选中的方块实体。 */
public record BindingSelection(BlockPos pos, boolean sign, long expires) implements CustomPacketPayload {
    private static final Type<BindingSelection> TYPE =
        NetworkProtocol.BINDING_SELECTION.type();
    private static final StreamCodec<RegistryFriendlyByteBuf, BindingSelection> CODEC = StreamCodec.composite(
        BlockPos.STREAM_CODEC, BindingSelection::pos, ByteBufCodecs.BOOL, BindingSelection::sign,
        ByteBufCodecs.VAR_LONG, BindingSelection::expires, BindingSelection::new);
    private static WeakReference<Player> viewer = new WeakReference<>(null);
    private static BindingSelection current;

    public static void register(NetworkRegistry registry) {
        registry.bind(TYPE, CODEC, (selection, context) -> {
            viewer = new WeakReference<>(context.player());
            current = selection.expires == 0 ? null : selection;
        });
    }

    public static BindingSelection preview(Player player) {
        //noinspection resource
        if (current != null && (viewer.get() != player || current.expires <= player.level().getGameTime())) {
            current = null;
        }
        return current;
    }

    @Override
    public @Nonnull Type<BindingSelection> type() {
        return TYPE;
    }
}
