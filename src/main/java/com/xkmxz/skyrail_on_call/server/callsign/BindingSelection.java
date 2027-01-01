package com.xkmxz.skyrail_on_call.server.callsign;

import com.xkmxz.skyrail_on_call.Skyrail_on_call;
import com.xkmxz.skyrail_on_call.server.train.runtime.NetworkTraffic.Channel;
import java.lang.ref.WeakReference;
import javax.annotation.Nonnull;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Player;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/** 仅用于本地高亮。服务端独立保存并校验玩家选中的方块实体。 */
public record BindingSelection(BlockPos pos, boolean sign, long expires) implements CustomPacketPayload {
    private static final Type<BindingSelection> TYPE =
        new Type<>(ResourceLocation.fromNamespaceAndPath(Skyrail_on_call.ID, "binding_selection"));
    private static final StreamCodec<RegistryFriendlyByteBuf, BindingSelection> CODEC = StreamCodec.composite(
        BlockPos.STREAM_CODEC, BindingSelection::pos, ByteBufCodecs.BOOL, BindingSelection::sign,
        ByteBufCodecs.VAR_LONG, BindingSelection::expires, BindingSelection::new);
    private static WeakReference<Player> viewer = new WeakReference<>(null);
    private static BindingSelection current;

    public static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("1").playToClient(TYPE, Channel.BINDING.measure(CODEC), (selection, context) -> {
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
