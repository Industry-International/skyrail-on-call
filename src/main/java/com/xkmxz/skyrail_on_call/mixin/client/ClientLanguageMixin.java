package com.xkmxz.skyrail_on_call.mixin.client;

import com.xkmxz.skyrail_on_call.train.template.TrainTemplates;
import java.util.List;
import net.minecraft.client.resources.language.ClientLanguage;
import net.minecraft.server.packs.resources.ResourceManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@SuppressWarnings("unused")
@Mixin(ClientLanguage.class)
abstract class ClientLanguageMixin {
    @Unique
    private List<String> skyrail$locales = List.of();

    @Inject(method = "loadFrom", at = @At("RETURN"))
    private static void skyrail$captureLocales(ResourceManager manager, List<String> locales, boolean rtl,
                                               CallbackInfoReturnable<ClientLanguage> callback) {
        ((ClientLanguageMixin) (Object) callback.getReturnValue()).skyrail$locales = List.copyOf(locales);
    }

    @Inject(method = "getOrDefault", at = @At("HEAD"), cancellable = true)
    private void skyrail$translateStylePack(String key, String fallback, CallbackInfoReturnable<String> callback) {
        if (!key.startsWith("skyrail_on_call.style_pack.")) {
            return;
        }
        for (String locale : skyrail$locales.reversed()) {
            String value = TrainTemplates.styleTranslation(locale, key);
            if (value != null) {
                callback.setReturnValue(value);
                return;
            }
        }
    }
}
