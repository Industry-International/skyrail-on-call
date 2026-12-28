package com.xkmxz.skyrail_on_call.train.template;

import net.minecraft.network.chat.Component;

public final class TemplateValidationException extends IllegalArgumentException {
    private final Component reason;

    public TemplateValidationException(String key, Object... args) {
        super(key);
        reason = Component.translatable("skyrail_on_call.template.error." + key, args);
    }

    public Component reason() {
        return reason;
    }

    @Override
    public String getMessage() {
        return reason.getString();
    }
}
