package com.xkmxz.skyrail_on_call.config;

import com.xkmxz.skyrail_on_call.Skyrail_on_call;
import java.nio.file.Path;
import net.neoforged.fml.loading.FMLPaths;

public final class CacheDirectories {
    private static Path root() {
        return FMLPaths.GAMEDIR.get().resolve("skyrail-navigation-cache");
    }

    public static Path map() {
        return root().resolve("map");
    }

    public static Path routes() {
        return root().resolve("routes");
    }

    public static Path trains() {
        return root().resolve("trains");
    }

    public static Path debug() {
        return root().resolve("debug");
    }

    public static Path monitor() {
        return root().resolve("monitor");
    }

    public static Path legacyTrain(Path file) {
        return FMLPaths.CONFIGDIR.get().resolve(Skyrail_on_call.ID).resolve("cache/carriages").resolve(file.getFileName());
    }

    public static Path legacyMonitor(Path file) {
        return FMLPaths.GAMEDIR.get().resolve("skyrail_on_call/monitor").resolve(file.getFileName());
    }

    private CacheDirectories() {}
}
