package com.xkmxz.skyrail_on_call.block.entity;

import com.xkmxz.skyrail_on_call.block.CallSigns;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

public final class TrainEditorEntity extends BlockEntity {
    private CompoundTag session;

    public TrainEditorEntity(BlockPos pos, BlockState state) {
        super(CallSigns.TRAIN_EDITOR_ENTITY.get(), pos, state);
    }

    public boolean active() {
        return session != null;
    }

    public CompoundTag session() {
        return session;
    }

    public void session(CompoundTag value) {
        session = value;
        setChanged();
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        if (session != null) tag.put("Session", session);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        session = tag.contains("Session", Tag.TAG_COMPOUND) ? tag.getCompound("Session") : null;
    }
}
