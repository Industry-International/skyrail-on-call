package com.xkmxz.skyrail_on_call.mixin.create;

import com.simibubi.create.content.trains.entity.Carriage;
import java.util.Map;
import net.minecraft.nbt.CompoundTag;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(value = Carriage.class, remap = false)
public interface CarriageAccess {
    @Accessor("serialisedEntity")
    CompoundTag skyrail$storedEntity();

    @Accessor("serialisedPassengers")
    Map<Integer, CompoundTag> skyrail$storedPassengers();
}
