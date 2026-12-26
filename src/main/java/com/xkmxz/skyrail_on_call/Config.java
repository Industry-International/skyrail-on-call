package com.xkmxz.skyrail_on_call;

import net.neoforged.fml.ModContainer;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.common.ModConfigSpec;

final class Config {
    private static final ModConfigSpec SPEC;
    private static final ModConfigSpec.IntValue EMPTY_TIMEOUT_SECONDS;
    private static final ModConfigSpec.ConfigValue<String> TRAIN_TEMPLATE;

    static {
        var builder = new ModConfigSpec.Builder();
        builder.translation("skyrail_on_call.configuration.temporaryTrain").push("temporaryTrain");
        EMPTY_TIMEOUT_SECONDS = builder
            .comment("临时列车持续无人乘坐多久后回收，单位为秒。按每秒 20 个游戏刻计算。")
            .translation("skyrail_on_call.configuration.emptyTimeoutSeconds")
            .defineInRange("emptyTimeoutSeconds", 120, 1, Integer.MAX_VALUE);
        TRAIN_TEMPLATE = builder
            .comment("叫车时使用的列车模板 ID，对应 train_templates 下的 JSON 文件名。")
            .translation("skyrail_on_call.configuration.trainTemplate")
            .define(TrainTemplates.CONFIG_KEY, TrainTemplates.DEFAULT_ID, TrainTemplates::validId);
        builder.pop();
        SPEC = builder.build();
    }

    static void register(ModContainer container) {
        TrainTemplates.installDefault();
        container.registerConfig(ModConfig.Type.COMMON, SPEC, Skyrail_on_call.ID + "/common.toml");
    }

    static long emptyTimeoutTicks() {
        return EMPTY_TIMEOUT_SECONDS.get() * 20L;
    }

    static String trainTemplate() {
        return TRAIN_TEMPLATE.get();
    }

    private Config() {
    }
}
