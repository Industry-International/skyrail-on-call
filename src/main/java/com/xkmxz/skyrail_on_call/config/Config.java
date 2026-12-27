package com.xkmxz.skyrail_on_call.config;

import com.xkmxz.skyrail_on_call.Skyrail_on_call;
import com.xkmxz.skyrail_on_call.train.template.TrainTemplates;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.common.ModConfigSpec;

public final class Config {
    private static final ModConfigSpec SPEC;
    private static final ModConfigSpec.IntValue EMPTY_TIMEOUT_SECONDS;
    private static final ModConfigSpec.DoubleValue MAX_CRUISE_SPEED;
    public static final int MAX_STATION_STOP_SECONDS = 600;
    private static final ModConfigSpec.IntValue STATION_STOP_SECONDS;
    private static final ModConfigSpec.IntValue CLAIM_LIMIT;
    private static final ModConfigSpec.IntValue CLAIM_COST_COUNT;
    private static final ModConfigSpec.ConfigValue<String> CLAIM_COST_ITEM;
    private static final ModConfigSpec.ConfigValue<String> TRAIN_TEMPLATE;

    static {
        var builder = new ModConfigSpec.Builder();
        builder.translation("skyrail_on_call.configuration.temporaryTrain").push("temporaryTrain");
        EMPTY_TIMEOUT_SECONDS = builder
            .comment("临时列车持续无人乘坐多久后回收，单位为秒。按每秒 20 个游戏刻计算。")
            .translation("skyrail_on_call.configuration.emptyTimeoutSeconds")
            .defineInRange("emptyTimeoutSeconds", 120, 1, Integer.MAX_VALUE);
        MAX_CRUISE_SPEED = builder
            .comment("列车自动巡航的最高速度，单位为格/秒。驾驶台的五挡使用此上限。")
            .translation("skyrail_on_call.configuration.maxCruiseSpeed")
            .defineInRange("maxCruiseSpeed", 12.0, 1.0, 40.0);
        STATION_STOP_SECONDS = builder.translation("skyrail_on_call.configuration.stationStopSeconds")
            .defineInRange("stationStopSeconds", 30, 1, MAX_STATION_STOP_SECONDS);
        TRAIN_TEMPLATE = builder
            .comment("Single-car template ID or pack_id:series_id. Missing selections fall back to imported/default.nbt.")
            .translation("skyrail_on_call.configuration.trainTemplate")
            .define(TrainTemplates.CONFIG_KEY, TrainTemplates.DEFAULT_ID, TrainTemplates::validSelection);
        builder.pop();
        builder.translation("skyrail_on_call.configuration.trainClaims").push("trainClaims");
        CLAIM_LIMIT = builder.translation("skyrail_on_call.configuration.claimLimit")
            .defineInRange("maxPerPlayer", 3, 0, Integer.MAX_VALUE);
        CLAIM_COST_ITEM = builder.translation("skyrail_on_call.configuration.claimCostItem")
            .define("costItem", "minecraft:gold_ingot",
                value -> value instanceof String id && ResourceLocation.tryParse(id) != null);
        CLAIM_COST_COUNT = builder.translation("skyrail_on_call.configuration.claimCostCount")
            .defineInRange("costCount", 16, 1, Integer.MAX_VALUE);
        builder.pop();
        SPEC = builder.build();
    }

    public static void register(ModContainer container) {
        TrainTemplates.installDefault();
        container.registerConfig(ModConfig.Type.COMMON, SPEC, Skyrail_on_call.ID + "/common.toml");
    }

    public static long emptyTimeoutTicks() {
        return EMPTY_TIMEOUT_SECONDS.get() * 20L;
    }

    public static String trainTemplate() {
        return TRAIN_TEMPLATE.get();
    }

    public static double maxCruiseSpeed() {
        return MAX_CRUISE_SPEED.get() / 20;
    }

    public static int stationStopSeconds() {
        return STATION_STOP_SECONDS.get();
    }

    public static int claimLimit() {
        return CLAIM_LIMIT.get();
    }

    public static ResourceLocation claimCostItem() {
        return ResourceLocation.parse(CLAIM_COST_ITEM.get());
    }

    public static int claimCostCount() {
        return CLAIM_COST_COUNT.get();
    }

    private Config() {
    }
}
