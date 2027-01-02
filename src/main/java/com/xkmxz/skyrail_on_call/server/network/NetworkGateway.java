package com.xkmxz.skyrail_on_call.server.network;

import com.xkmxz.skyrail_on_call.network.NetworkProtocol;
import com.xkmxz.skyrail_on_call.server.train.network.TrainSyncQueue;
import com.xkmxz.skyrail_on_call.server.train.runtime.NetworkTraffic;
import net.createmod.catnip.platform.CatnipServices;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.handling.IPayloadContext;

public final class NetworkGateway {
    private NetworkGateway() {}

    public static void send(ServerPlayer player, CustomPacketPayload packet) {
        NetworkProtocol.checkDirection(packet, false);
        PacketDistributor.sendToPlayer(player, packet);
    }

    public static void reply(IPayloadContext context, CustomPacketPayload packet) {
        NetworkProtocol.checkDirection(packet, context.flow().isClientbound());
        context.reply(packet);
    }

    public static void broadcast(MinecraftServer server, NetworkTraffic traffic, TrainSyncQueue.Broadcast update) {
        traffic.track(update.packet());
        CatnipServices.NETWORK.sendToAllClients(update.packet());
        traffic.broadcast(server.getTickCount(), update.event(), update.train().id(), server.getPlayerList().getPlayerCount());
    }
}
