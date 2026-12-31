package com.xkmxz.skyrail_on_call.block.entity;

import com.xkmxz.skyrail_on_call.block.CallSigns;
import com.xkmxz.skyrail_on_call.server.callsign.BoundCallStops;
import com.xkmxz.skyrail_on_call.server.callsign.NavigationStations;
import net.minecraft.core.GlobalPos;
import com.xkmxz.skyrail_on_call.train.template.StationNameGroup.StationName;
import com.xkmxz.skyrail_on_call.server.callsign.StationBindings;
import java.util.UUID;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

public final class CallSignEntity extends BlockEntity {
    private BlockPos track;
    private StationName localName;
    private UUID nameOwner;
    private long legacyDeleteReadyAt;
    private long nextDeleteCheck;

    public boolean tryCheckDeletion(long now) {
        if (now < nextDeleteCheck) return false;
        nextDeleteCheck = now + 20;
        return true;
    }

    public CallSignEntity(BlockPos pos, BlockState state) {
        super(CallSigns.CALL_SIGN_ENTITY.get(), pos, state);
    }

    public BlockPos track() {
        if (level instanceof ServerLevel server) {
            var link = StationBindings.get(server).at(worldPosition);
            if (link != null) return link.track();
        }
        return track;
    }

    public BlockPos originalTrack() {
        return track;
    }

    @Nullable
    public StationName localName() {
        return localName;
    }

    public void setLocalName(StationName name) {
        localName = name;
        setChanged();
    }

    @Nullable
    public UUID nameOwner() {
        return nameOwner;
    }

    public void claimName(UUID player) {
        if (nameOwner == null) {
            nameOwner = player;
            setChanged();
        }
    }

    public void bind(BlockPos pos) {
        if (level instanceof ServerLevel server) {
            if (StationBindings.get(server).at(worldPosition) != null) return;
            BoundCallStops.remove(server, this);
        }
        track = pos.immutable();
        if (level instanceof ServerLevel server) {
            BoundCallStops.add(server, this);
        }
        setChanged();
    }

    @Override
    public void onLoad() {
        super.onLoad();
        if (level instanceof ServerLevel server) {
            if (legacyDeleteReadyAt > server.getGameTime()) {
                var stations = NavigationStations.get(server);
                var key = GlobalPos.of(server.dimension(), worldPosition);
                stations.rememberDeletion(key, server.getGameTime(), Math.max(legacyDeleteReadyAt, stations.deleteReadyAt(key)));
            }
            legacyDeleteReadyAt = 0;
            BoundCallStops.add(server, this);
        }
    }

    @Override
    public void setRemoved() {
        if (level instanceof ServerLevel server) {
            BoundCallStops.remove(server, this);
        }
        super.setRemoved();
    }

    @Override
    public void onChunkUnloaded() {
        if (level instanceof ServerLevel server) {
            BoundCallStops.remove(server, this);
        }
        super.onChunkUnloaded();
    }

    @Override
    protected void saveAdditional(@Nonnull CompoundTag tag, @Nonnull HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        if (legacyDeleteReadyAt > 0) tag.putLong("DeleteReadyAt", legacyDeleteReadyAt);
        if (track != null) {
            tag.putLong("Track", track.asLong());
        }
        if (localName != null) tag.putString("PlacementName", localName.json());
        if (nameOwner != null) tag.putUUID("NameOwner", nameOwner);
    }

    @Override
    protected void loadAdditional(@Nonnull CompoundTag tag, @Nonnull HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        legacyDeleteReadyAt = tag.getLong("DeleteReadyAt");
        track = tag.contains("Track", Tag.TAG_LONG) ? BlockPos.of(tag.getLong("Track")) : null;
        nameOwner = tag.hasUUID("NameOwner") ? tag.getUUID("NameOwner") : null;
        localName = null;
        if (tag.contains("PlacementName", Tag.TAG_STRING)) {
            try {
                localName = new StationName(tag.getString("PlacementName"));
            } catch (RuntimeException invalid) {
                // Invalid optional name data must not prevent the sign from loading.
            }
        }
    }
}
