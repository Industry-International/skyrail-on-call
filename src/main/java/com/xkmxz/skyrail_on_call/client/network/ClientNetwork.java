package com.xkmxz.skyrail_on_call.client.network;

import com.xkmxz.skyrail_on_call.network.NetworkProtocol;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.neoforged.neoforge.network.PacketDistributor;

public final class ClientNetwork {
    private ClientNetwork() {}

    public static void send(CustomPacketPayload packet) {
        NetworkProtocol.checkDirection(packet, true);
        PacketDistributor.sendToServer(packet);
    }
}
