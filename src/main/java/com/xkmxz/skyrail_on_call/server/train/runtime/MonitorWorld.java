package com.xkmxz.skyrail_on_call.server.train.runtime;

import java.util.UUID;
import javax.annotation.Nonnull;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;

public final class MonitorWorld extends SavedData {
    private static final Factory<MonitorWorld> FACTORY = new Factory<>(MonitorWorld::new,
        (tag, registries) -> tag.hasUUID("WorldId") ? new MonitorWorld(tag.getUUID("WorldId")) : new MonitorWorld(), null);
    private final UUID id;

    private MonitorWorld() {
        this(UUID.randomUUID());
        setDirty();
    }

    private MonitorWorld(UUID id) {
        this.id = id;
    }

    public static UUID id(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(FACTORY, "skyrail_on_call_monitor").id;
    }

    @Override
    public @Nonnull CompoundTag save(@Nonnull CompoundTag tag, @Nonnull HolderLookup.Provider registries) {
        tag.putUUID("WorldId", id);
        return tag;
    }
}
