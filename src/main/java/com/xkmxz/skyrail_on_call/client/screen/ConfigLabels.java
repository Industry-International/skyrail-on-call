package com.xkmxz.skyrail_on_call.client.screen;

import com.xkmxz.skyrail_on_call.train.template.TrainTemplates;
import net.minecraft.network.chat.Component;

final class ConfigLabels {
    static Component label(String key, Object... arguments) {
        return Component.translatable("skyrail_on_call.config_screen." + key, arguments);
    }

    static Component missingBlocks(String series) {
        var blocks = TrainTemplates.missingSeriesBlocks().get(series);
        return label("missing_series_blocks", String.join(", ", blocks.stream().map(Object::toString).toList()));
    }

    static Component packDependencies(String pack) {
        var detail = Component.empty();
        TrainTemplates.missingSeriesBlocks().keySet().stream().filter(id -> id.startsWith(pack + ":")).forEach(id -> {
            if (!detail.getSiblings().isEmpty()) detail.append("\n");
            detail.append(TrainTemplates.groupLabel(id, Component.literal(id))).append("\n").append(missingBlocks(id));
        });
        return detail;
    }

    private ConfigLabels() {}
}
