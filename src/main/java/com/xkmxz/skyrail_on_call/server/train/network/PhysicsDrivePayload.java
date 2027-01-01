package com.xkmxz.skyrail_on_call.server.train.network;

import com.xkmxz.skyrail_on_call.Skyrail_on_call;
import com.xkmxz.skyrail_on_call.server.train.runtime.NetworkTraffic.Channel;
import com.xkmxz.skyrail_on_call.server.train.physics.PhysicsDriving;
import java.util.function.Consumer;
import javax.annotation.Nonnull;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

public record PhysicsDrivePayload(int session, int action) implements CustomPacketPayload {
    public static final int FORWARD = 1;
    public static final int BACKWARD = 2;
    public static final int LEFT = 4;
    public static final int RIGHT = 8;
    public static final int BRAKE = 16;
    public static final int MOVEMENT_MASK = 31;
    public static final int LEAVE = 32;
    public static final int TOGGLE_CRUISE = 33;
    public static final int GEAR_UP = 34;
    public static final int GEAR_DOWN = 35;
    public static final int SKIP_STATION = 36;
    public static final int OPEN_SETTINGS = 37;

    private static final Type<PhysicsDrivePayload> TYPE =
        new Type<>(ResourceLocation.fromNamespaceAndPath(Skyrail_on_call.ID, "physics_drive"));
    private static final StreamCodec<RegistryFriendlyByteBuf, PhysicsDrivePayload> CODEC = StreamCodec.composite(
        ByteBufCodecs.VAR_INT, PhysicsDrivePayload::session,
        ByteBufCodecs.VAR_INT, PhysicsDrivePayload::action,
        PhysicsDrivePayload::new);
    private static Consumer<State> clientHandler = state -> {};

    public record State(int session, int gear) implements CustomPacketPayload {
        private static final Type<State> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(Skyrail_on_call.ID, "physics_drive_state"));
        private static final StreamCodec<RegistryFriendlyByteBuf, State> CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, State::session, ByteBufCodecs.VAR_INT, State::gear, State::new);

        @Override
        @Nonnull
        public Type<State> type() {
            return TYPE;
        }
    }

    public static void setClientHandler(Consumer<State> handler) {
        clientHandler = handler;
    }

    public static void register(RegisterPayloadHandlersEvent event) {
        var registrar = event.registrar("1");
        registrar.playToServer(TYPE, Channel.PHYSICS_INPUT.measure(CODEC), (payload, context) -> {
            if (context.player() instanceof ServerPlayer player
                && ModList.get().isLoaded("simurail") && ModList.get().isLoaded("sable")) {
                PhysicsDriving.input(player, payload);
            }
        });
        registrar.playToClient(State.TYPE, Channel.PHYSICS_STATE.measure(State.CODEC), (payload, context) -> clientHandler.accept(payload));
    }

    @Override
    @Nonnull
    public Type<PhysicsDrivePayload> type() {
        return TYPE;
    }
}
