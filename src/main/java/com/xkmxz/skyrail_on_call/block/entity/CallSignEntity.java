package com.xkmxz.skyrail_on_call.block.entity;

import com.xkmxz.skyrail_on_call.block.CallSigns;
import com.xkmxz.skyrail_on_call.server.callsign.BoundCallStops;
import javax.annotation.Nonnull;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

public final class CallSignEntity extends BlockEntity {
    private BlockPos track;

    public CallSignEntity(BlockPos pos, BlockState state) {
        super(CallSigns.CALL_SIGN_ENTITY.get(), pos, state);
    }

    public BlockPos track() {
        return track;
    }

    public void bind(BlockPos pos) {
        if (level instanceof ServerLevel server) {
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
        if (track != null) {
            tag.putLong("Track", track.asLong());
        }
    }

    @Override
    protected void loadAdditional(@Nonnull CompoundTag tag, @Nonnull HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        track = tag.contains("Track", Tag.TAG_LONG) ? BlockPos.of(tag.getLong("Track")) : null;
    }
}
