package com.xkmxz.skyrail_on_call.server.train.lifecycle;

import com.mojang.logging.LogUtils;
import com.xkmxz.skyrail_on_call.config.CacheDirectories;
import com.xkmxz.skyrail_on_call.train.template.TrainTemplate;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import com.xkmxz.skyrail_on_call.server.train.cache.CacheSession;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.nio.file.attribute.FileTime;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.stream.Collectors;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.fml.ModList;
import org.slf4j.Logger;

final class CarriageDiskCache {
    // Increment when changing how blueprint contraptions are assembled or serialized.
    private static final int FORMAT = 1;
    private static final long MAX_FILE_BYTES = 4 * 1024 * 1024;
    private static final long MAX_NBT_BYTES = 32 * 1024 * 1024;
    private static final Logger LOGGER = LogUtils.getLogger();

    record Lookup(Path file, TemplateContraptions.Snapshot snapshot) {}

    static CompoundTag input(ServerLevel level, TrainTemplate template, Direction forward) {
        var input = new CompoundTag();
        input.putInt("Format", FORMAT);
        input.put("Structure", template.structure().save(new CompoundTag()).copy());
        input.putLong("Anchor", template.anchor().asLong());
        input.putString("Rotation", template.rotation().name());
        input.putString("Forward", forward.getSerializedName());
        var server = level.getServer();
        input.putString("World", server.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize().toString());
        input.putString("Dimension", level.dimension().location().toString());
        input.putInt("MinHeight", level.getMinBuildHeight());
        input.putInt("Height", level.getHeight());
        input.putString("Packs", String.join("\\n", server.getPackRepository().getSelectedIds()));
        input.putString("Mods", ModVersions.VALUE);
        return input;
    }

    static Lookup load(CompoundTag input, CacheSession session) {
        Path file = null;
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            try (var output = new DataOutputStream(new DigestOutputStream(OutputStream.nullOutputStream(), digest))) {
                NbtIo.write(input, output);
            }
            String hash = HexFormat.of().formatHex(digest.digest());
            var directory = CacheDirectories.trains();
            if (!session.active()) return new Lookup(null, null);
            Files.createDirectories(directory);
            file = directory.resolve(hash + ".nbt");
            Path source = CacheDirectories.trainSource(file);
            if (Files.isRegularFile(source, LinkOption.NOFOLLOW_LINKS) && Files.size(source) <= MAX_FILE_BYTES) {
                var tag = NbtIo.readCompressed(source, NbtAccounter.create(MAX_NBT_BYTES));
                if (hash.equals(tag.getString("Key")) && tag.contains("Carriage", Tag.TAG_COMPOUND)
                    && tag.contains("Actors", Tag.TAG_LONG_ARRAY)) {
                    var actors = Arrays.stream(tag.getLongArray("Actors")).mapToObj(BlockPos::of).toList();
                    if (session.active()) touch(source);
                    LOGGER.debug("Loaded carriage cache {}", file);
                    return new Lookup(file, new TemplateContraptions.Snapshot(tag.getCompound("Carriage"), actors));
                }
            }
        } catch (IOException | RuntimeException | NoSuchAlgorithmException error) {
            LOGGER.debug("Could not read carriage cache {}", file, error);
        }
        return new Lookup(file, null);
    }

    static boolean save(Path file, TemplateContraptions.Snapshot snapshot, CacheSession session) {
        if (file == null) return false;
        try {
            var tag = new CompoundTag();
            tag.putString("Key", file.getFileName().toString().replace(".nbt", ""));
            tag.put("Carriage", snapshot.data());
            tag.putLongArray("Actors", snapshot.actors().stream().mapToLong(BlockPos::asLong).toArray());
            Path staging = Files.createTempFile(file.getParent(), "carriage-", ".tmp");
            try {
                NbtIo.writeCompressed(tag, staging);
                if (Files.size(staging) <= MAX_FILE_BYTES && tag.sizeInBytes() <= MAX_NBT_BYTES) {
                    return session.publish(staging, file);
                }
            } finally {
                Files.deleteIfExists(staging);
            }
        } catch (IOException | RuntimeException error) {
            LOGGER.debug("Could not write carriage cache {}", file, error);
        }
        return false;
    }

    private static void touch(Path file) {
        try {
            Files.setLastModifiedTime(file, FileTime.fromMillis(System.currentTimeMillis()));
        } catch (IOException ignored) {
            // A read-only cache can still serve this entry.
        }
    }

    private static final class ModVersions {
        static final String VALUE = ModList.get().getMods().stream()
            .map(mod -> mod.getModId() + "=" + mod.getVersion()).sorted()
            .collect(Collectors.joining("\\n"));
    }

    private CarriageDiskCache() {}
}
