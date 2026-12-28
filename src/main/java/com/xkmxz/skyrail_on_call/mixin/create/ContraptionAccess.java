package com.xkmxz.skyrail_on_call.mixin.create;

import com.simibubi.create.content.contraptions.Contraption;
import java.util.List;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(value = Contraption.class, remap = false)
public interface ContraptionAccess {
    @Accessor("superglue")
    List<AABB> skyrail$superglue();
}
