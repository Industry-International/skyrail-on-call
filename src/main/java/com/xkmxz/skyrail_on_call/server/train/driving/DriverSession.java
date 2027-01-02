package com.xkmxz.skyrail_on_call.server.train.driving;

import com.simibubi.create.content.trains.entity.CarriageContraptionEntity;
import com.xkmxz.skyrail_on_call.server.train.journey.CallJourney.StopReason;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

public final class DriverSession {
    final CarriageContraptionEntity entity;
    final BlockPos controls;
    final UUID driver;
    final UUID claimant;
    final int direction;
    StopReason reason = StopReason.NONE;
    Component lastMessage;
    Component heldCallStop;
    int nextMessage;
    int unavailableUntil;

    DriverSession(CarriageContraptionEntity entity, BlockPos controls, UUID driver, UUID claimant, int direction) {
        this.entity = entity;
        this.controls = controls.immutable();
        this.driver = driver;
        this.claimant = claimant;
        this.direction = direction;
    }

    public boolean belongsTo(ServerPlayer player) {
        return driver.equals(player.getUUID());
    }

    @SuppressWarnings("resource")
    boolean isDriver(ServerPlayer player) {
        return player != null && player.isAlive() && !player.isSpectator() && player.level() == entity.level()
            && belongsTo(player) && entity.isAlive()
            && entity.getControllingPlayer().filter(driver::equals).isPresent()
            && entity.canInteractWithBlock(player, controls, 8);
    }
}
