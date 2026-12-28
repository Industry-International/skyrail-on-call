package com.xkmxz.skyrail_on_call.mixin.tongdarailway;

import com.hxzhitang.tongdarailway.structure.StationTemplate;
import com.hxzhitang.tongdarailway.worldgen.RailwayFeature;
import com.xkmxz.skyrail_on_call.config.Config;
import com.xkmxz.skyrail_on_call.server.worldgen.OfficialStationCallSigns;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = RailwayFeature.class, remap = false)
abstract class OfficialRailwayFeatureMixin {
    @Inject(method = "placeStation", at = @At("RETURN"))
    private static void skyrail$placeCallSign(ChunkPos chunk, Vec3 center, StationTemplate station,
                                            WorldGenLevel level, CallbackInfo ci) {
        Config.StationMode mode = Config.stationMode();
        if (mode == Config.StationMode.AUTO || mode == Config.StationMode.OFFICIAL) {
            OfficialStationCallSigns.place(level, chunk, center, station);
        }
    }
}
