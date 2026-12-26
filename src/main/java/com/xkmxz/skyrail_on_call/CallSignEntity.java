package com.xkmxz.skyrail_on_call;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

final class CallSignEntity extends BlockEntity {
    private BlockPos track;

    CallSignEntity(BlockPos pos, BlockState state) {
        super(Skyrail_on_call.CALL_SIGN_ENTITY.get(), pos, state);
    }

    BlockPos track() {
        return track;
    }

    void bind(BlockPos pos) {
        track = pos.immutable();
        setChanged();
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        if (track != null) {
            tag.putLong("Track", track.asLong());
        }
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        track = tag.contains("Track", Tag.TAG_LONG) ? BlockPos.of(tag.getLong("Track")) : null;
    }
}
