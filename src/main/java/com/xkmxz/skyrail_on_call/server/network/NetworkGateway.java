package com.xkmxz.skyrail_on_call.server.network;

import com.xkmxz.skyrail_on_call.network.NetworkProtocol;
import com.xkmxz.skyrail_on_call.server.train.runtime.NetworkTraffic;
import java.util.UUID;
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

    static void broadcast(MinecraftServer server, NetworkTraffic traffic, UUID train, String event,
                          int cars, int estimate, CustomPacketPayload packet) {
        traffic.track(packet, cars, estimate);
        CatnipServices.NETWORK.sendToAllClients(packet);
        traffic.broadcast(server.getTickCount(), event, train, server.getPlayerList().getPlayerCount());
    }
}
