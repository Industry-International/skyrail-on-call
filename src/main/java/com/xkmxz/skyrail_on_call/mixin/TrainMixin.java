
package com.xkmxz.skyrail_on_call.mixin;

import com.simibubi.create.content.trains.entity.Train;
import com.simibubi.create.content.trains.graph.DimensionPalette;
import com.simibubi.create.content.trains.graph.TrackGraph;
import com.xkmxz.skyrail_on_call.train.TemporaryTrain;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = Train.class, remap = false)
abstract class TrainMixin implements TemporaryTrain {
    @Unique private GlobalPos skyrail$station;
    @Unique private long skyrail$emptySince = -1;

    @Override
    public GlobalPos skyrail$station() {
        return skyrail$station;
    }

    @Override
    public void skyrail$station(GlobalPos station) {
        skyrail$station = station;
    }

    @Override
    public long skyrail$emptySince() {
        return skyrail$emptySince;
    }

    @Override
    public void skyrail$emptySince(long gameTime) {
        skyrail$emptySince = gameTime;
    }

    @Inject(method = "write", at = @At("RETURN"))
    private void skyrail$save(DimensionPalette dimensions, HolderLookup.Provider registries,
                             CallbackInfoReturnable<CompoundTag> callback) {
        if (skyrail$station != null) {
            CompoundTag tag = new CompoundTag();
            tag.putString("Dimension", skyrail$station.dimension().location().toString());
            tag.putLong("Sign", skyrail$station.pos().asLong());
            tag.putLong("EmptySince", skyrail$emptySince);
            callback.getReturnValue().put("skyrail_on_call", tag);
        }
    }

    @Inject(method = "read", at = @At("RETURN"))
    private static void skyrail$load(CompoundTag train, HolderLookup.Provider registries,
                                   Map<UUID, TrackGraph> graphs, DimensionPalette dimensions,
                                   CallbackInfoReturnable<Train> callback) {
        CompoundTag tag = train.getCompound("skyrail_on_call");
        ResourceLocation dimension = ResourceLocation.tryParse(tag.getString("Dimension"));
        if (dimension != null && tag.contains("Sign", Tag.TAG_LONG)) {
            TemporaryTrain data = (TemporaryTrain) callback.getReturnValue();
            data.skyrail$station(GlobalPos.of(ResourceKey.create(Registries.DIMENSION, dimension),
                BlockPos.of(tag.getLong("Sign"))));
            data.skyrail$emptySince(tag.contains("EmptySince", Tag.TAG_LONG) ? tag.getLong("EmptySince") : -1);
        }
    }
}
