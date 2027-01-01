package com.xkmxz.skyrail_on_call.mixin.client;

import com.xkmxz.skyrail_on_call.client.input.CruiseControls;
import net.minecraft.client.KeyboardHandler;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@SuppressWarnings("unused")
@Mixin(KeyboardHandler.class)
abstract class KeyboardHandlerMixin {
    @Inject(method = "keyPress", at = @At("HEAD"), cancellable = true)
    private void skyrail$prioritizeCruise(long window, int key, int scancode, int action, int modifiers,
                                         CallbackInfo callback) {
        if (window == Minecraft.getInstance().getWindow().getWindow() && CruiseControls.handleKey(key, scancode, action)) {
            callback.cancel();
        }
    }
}
