package com.xkmxz.skyrail_on_call;

import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.common.ModConfigSpec;

final class Config {
    private static final ModConfigSpec SPEC;
    private static final ModConfigSpec.IntValue EMPTY_TIMEOUT_SECONDS;

    static {
        var builder = new ModConfigSpec.Builder();
        builder.translation("skyrail_on_call.configuration.temporaryTrain").push("temporaryTrain");
        EMPTY_TIMEOUT_SECONDS = builder
            .comment("临时列车持续无人乘坐多久后回收，单位为秒。按每秒 20 个游戏刻计算。")
            .translation("skyrail_on_call.configuration.emptyTimeoutSeconds")
            .defineInRange("emptyTimeoutSeconds", 120, 1, Integer.MAX_VALUE);
        builder.pop();
        SPEC = builder.build();
    }

    static void register(ModContainer container) {
        Path templates = FMLPaths.CONFIGDIR.get().resolve(Skyrail_on_call.ID).resolve("train_templates");
        try {
            Files.createDirectories(templates);
        } catch (IOException error) {
            LogUtils.getLogger().warn("无法创建列车模板目录 {}", templates, error);
        }
        container.registerConfig(ModConfig.Type.COMMON, SPEC, Skyrail_on_call.ID + "/common.toml");
    }

    static long emptyTimeoutTicks() {
        return EMPTY_TIMEOUT_SECONDS.get() * 20L;
    }

    private Config() {
    }
}
