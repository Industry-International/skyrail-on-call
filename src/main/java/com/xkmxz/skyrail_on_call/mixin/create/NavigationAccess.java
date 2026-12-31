package com.xkmxz.skyrail_on_call.mixin.create;

import com.simibubi.create.content.trains.entity.Navigation;
import com.simibubi.create.content.trains.signal.SignalBoundary;
import java.util.Map;
import java.util.UUID;
import net.createmod.catnip.data.Pair;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(value = Navigation.class, remap = false)
public interface NavigationAccess {
    @Accessor("waitingForChainedGroups")
    Map<UUID, Pair<SignalBoundary, Boolean>> skyrail$waitingGroups();
}
