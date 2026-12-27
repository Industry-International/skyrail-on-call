package com.xkmxz.skyrail_on_call.client.config;

import com.xkmxz.skyrail_on_call.Skyrail_on_call;
import com.xkmxz.skyrail_on_call.train.template.TrainTemplates;
import java.util.Objects;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.gui.ConfigurationScreen;
import net.neoforged.neoforge.client.gui.ConfigurationScreen.ConfigurationSectionScreen.Element;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;

@Mod(value = Skyrail_on_call.ID, dist = Dist.CLIENT)
public final class ClientConfig {
    public ClientConfig(ModContainer container) {
        container.registerExtensionPoint(IConfigScreenFactory.class,
            (mod, parent) -> new ConfigurationScreen(mod, parent, (context, key, original) -> {
                if (!TrainTemplates.CONFIG_KEY.equals(key)
                    || !(original.widget() instanceof EditBox templateId)) {
                    return original;
                }
                var choices = TrainTemplates.choices();
                if (choices.isEmpty()) {
                    return original;
                }
                String selected = templateId.getValue();
                Component name = Objects.requireNonNullElseGet(original.name(),
                    () -> Component.translatable("skyrail_on_call.configuration.trainTemplate"));
                Component tooltip = original.tooltip();
                var button = CycleButton.<String>builder(id -> Component.literal(choices.get(id)))
                    .withValues(choices.keySet())
                    .withInitialValue(choices.containsKey(selected) ? selected : choices.keySet().iterator().next())
                    .withTooltip(id -> Tooltip.create(tooltip == null ? Component.literal(id)
                        : Component.empty().append(tooltip).append("\n").append(id)))
                    .displayOnlyValue()
                    .create(0, 0, templateId.getWidth(), templateId.getHeight(), name,
                        (widget, id) -> templateId.setValue(id));
                return new Element(original.name(), tooltip, button);
            }));
    }
}
