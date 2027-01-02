package com.xkmxz.skyrail_on_call.config;

import com.xkmxz.skyrail_on_call.Skyrail_on_call;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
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

    public static Path monitorSource(Path file) {
        return migrate(file, FMLPaths.GAMEDIR.get().resolve("skyrail_on_call/monitor"));
    }

    // 在读取线程按需迁移。旧目录只用于回退读取，写入始终使用新路径。
    private static Path migrate(Path file, Path directory) {
        if (Files.exists(file)) return file;
        Path legacy = directory.resolve(file.getFileName());
        if (!Files.isRegularFile(legacy, LinkOption.NOFOLLOW_LINKS)) return file;
        try {
            Files.createDirectories(file.getParent());
            return Files.move(legacy, file);
        } catch (IOException ignored) {
            return Files.exists(file) ? file : legacy;
        }
    }

    private CacheDirectories() {}
}
