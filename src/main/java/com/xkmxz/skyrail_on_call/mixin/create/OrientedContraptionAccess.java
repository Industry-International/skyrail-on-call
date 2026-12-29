package com.xkmxz.skyrail_on_call.mixin.create;

import com.simibubi.create.content.contraptions.OrientedContraptionEntity;
import com.simibubi.create.content.contraptions.StructureTransform;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(value = OrientedContraptionEntity.class, remap = false)
public interface OrientedContraptionAccess {
    @Invoker("makeStructureTransform")
    StructureTransform skyrail$makeStructureTransform();
}
