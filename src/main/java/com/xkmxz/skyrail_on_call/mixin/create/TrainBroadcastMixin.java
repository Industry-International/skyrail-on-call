package com.xkmxz.skyrail_on_call.mixin.create;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.simibubi.create.content.trains.entity.AddTrainPacket;
import com.simibubi.create.content.trains.entity.RemoveTrainPacket;
import com.xkmxz.skyrail_on_call.server.train.runtime.NetworkTraffic;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@SuppressWarnings("unused")
@Mixin(value = {AddTrainPacket.class, RemoveTrainPacket.class}, remap = false)
abstract class TrainBroadcastMixin {
    // 两个包都通过 StreamCodec.map 创建编解码器，保留 Create 的原始编码和解码。
    @ModifyExpressionValue(method = "<clinit>", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/network/codec/StreamCodec;map(Ljava/util/function/Function;Ljava/util/function/Function;)Lnet/minecraft/network/codec/StreamCodec;"))
    private static <B extends ByteBuf, T extends CustomPacketPayload> StreamCodec<B, T> skyrail$measure(
        StreamCodec<B, T> codec) {
        return NetworkTraffic.measureBroadcast(codec);
    }
}
