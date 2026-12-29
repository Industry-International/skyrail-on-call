package com.xkmxz.skyrail_on_call.config;

import java.nio.file.Path;
import net.neoforged.fml.loading.FMLPaths;

public final class CacheDirectories {
    public static Path map() {
        return FMLPaths.GAMEDIR.get().resolve("skyrail-navigation-cache").resolve("map");
    }

    public static Path trains() {
        return FMLPaths.GAMEDIR.get().resolve("skyrail-navigation-cache").resolve("trains");
    }

    private CacheDirectories() {}
}
