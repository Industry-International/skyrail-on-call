package com.xkmxz.skyrail_on_call.mixin.tongdarailway;

import com.hxzhitang.tongdarailway.railway.CloudLines.Station;
import com.hxzhitang.tongdarailway.worldgen.RailwayFeature;
import com.xkmxz.skyrail_on_call.config.Config;
import com.xkmxz.skyrail_on_call.server.worldgen.StationCallSigns;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.WorldGenLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = RailwayFeature.class, remap = false)
abstract class RailwayFeatureMixin {
    @Inject(method = "station", at = @At("RETURN"))
    private static void skyrail$placeCallSign(WorldGenLevel level, ChunkPos chunk, Station station, CallbackInfo ci) {
        Config.StationMode mode = Config.stationMode();
        if (mode == Config.StationMode.AUTO || mode == Config.StationMode.SKYEXPLORER) {
            StationCallSigns.place(level, chunk, station);
        }
    }
}
