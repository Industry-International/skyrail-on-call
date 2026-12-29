package com.xkmxz.skyrail_on_call.client.screen;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.util.zip.ZipFile;
import net.minecraft.client.multiplayer.ClientLevel;
import net.neoforged.fml.ModList;

final class XaeroTerrain {
    static final int REGION_SHIFT = 9;
    static final int SAMPLE_SHIFT = 2;
    static final int SIDE = 1 << (REGION_SHIFT - SAMPLE_SHIFT);
    private static final int TEXTURE_SIDE = 64;

    record Session(Path directory, String subworld) {}

    static boolean isInstalled() {
        return ModList.get().isLoaded("xaeroworldmap");
    }

    static Session session(ClientLevel level, boolean multiplayer) {
        try {
            Class<?> sessionType = Class.forName("xaero.map.WorldMapSession");
            Object session = sessionType.getMethod("getCurrentSession").invoke(null);
            if (session == null) return null;
            Object processor = sessionType.getMethod("getMapProcessor").invoke(session);
            Class<?> type = processor.getClass();
            if (type.getMethod("getWorld").invoke(processor) != level
                || (boolean) type.getMethod("isWaitingForWorldUpdate").invoke(processor)
                || !(boolean) type.getMethod("isMapWorldUsable").invoke(processor)) return null;
            String world = (String) type.getMethod("getCurrentWorldId").invoke(processor);
            String dimension = (String) type.getMethod("getCurrentDimId").invoke(processor);
            String subworld = (String) type.getMethod("getCurrentMWId").invoke(processor);
            if (world == null || dimension == null) return null;
            if (multiplayer && !isCurrentSubworldConfirmed(processor, level, subworld)) return null;
            Object storage = type.getMethod("getMapSaveLoad").invoke(processor);
            Path folder = (Path) storage.getClass().getMethod("getMWSubFolder", String.class, String.class, String.class)
                .invoke(storage, world, dimension, subworld);
            int version = (int) type.getMethod("getGlobalVersion").invoke(processor);
            return folder == null ? null
                : new Session(folder.resolve("cache_" + version).toAbsolutePath().normalize(), subworld);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException ignored) {
            return null;
        }
    }

    private static boolean isCurrentSubworldConfirmed(Object processor, ClientLevel level, String subworld)
        throws ReflectiveOperationException {
        var type = processor.getClass();
        // Xaero can select a read-only preview before the current subworld is confirmed.
        if (subworld == null || !(boolean) type.getMethod("isCurrentMultiworldWritable").invoke(processor)) {
            return false;
        }
        Object mapWorld = type.getMethod("getMapWorld").invoke(processor);
        var worldType = mapWorld.getClass();
        return level.dimension().equals(worldType.getMethod("getCurrentDimensionId").invoke(mapWorld))
            && level.dimension().equals(worldType.getMethod("getFutureDimensionId").invoke(mapWorld))
            && subworld.equals(worldType.getMethod("getFutureMultiworldUnsynced").invoke(mapWorld));
    }

    // Xaero World Map 1.46 leaf-cache format 1.25. Read the surface colour plane only.
    static int[] read(Path file) throws IOException {
        try (var zip = new ZipFile(file.toFile())) {
            var entry = zip.getEntry("cache.xaero");
            if (entry == null || entry.getSize() > 8 * 1024 * 1024) return null;
            try (var in = new DataInputStream(new BufferedInputStream(zip.getInputStream(entry)))) {
                if (in.readInt() != 0x10019) return null;
                in.skipNBytes(12);
                if (in.readInt() != Integer.MAX_VALUE) return null;
                in.skipNBytes(4);
                for (int i = 0; in.readUnsignedByte() != 255; i++) {
                    if (i >= 64) throw new IOException("Invalid Xaero texture index");
                    in.skipNBytes(4);
                }
                int biomes = count(in);
                for (int i = 0; i < biomes; i++) {
                    int kind = in.readUnsignedByte();
                    if (kind == 0) in.skipNBytes(in.readUnsignedShort());
                    else if (kind != 255) in.skipNBytes(4);
                }
                int[] colors = new int[SIDE * SIDE];
                for (int tile = in.readUnsignedByte(); tile != 255; tile = in.readUnsignedByte()) {
                    int x = tile >> 4, z = tile & 15;
                    if (x >= 8 || z >= 8) throw new IOException("Invalid Xaero tile coordinates");
                    boolean compressed = in.readBoolean();
                    int format = in.readInt();
                    int length = in.readInt();
                    if (length < 0 || length > 16384) throw new IOException("Invalid Xaero texture size");
                    byte[] pixels = new byte[length];
                    in.readFully(pixels);
                    if (!compressed && format == 32856 && length == 16384) sample(colors, pixels, x, z);
                    in.skipNBytes(1 + 2 * 1024 * Long.BYTES);
                    int palette = count(in);
                    for (int i = 0; i < palette; i++) {
                        if (in.readInt() != -1) in.skipNBytes(2);
                    }
                    if (palette > 0 && in.readBoolean()) in.skipNBytes(1024 * Long.BYTES);
                }
                return colors;
            }
        }
    }

    private static int count(DataInputStream in) throws IOException {
        int value = in.readInt();
        if (value < 0 || value > 4096) throw new IOException("Invalid Xaero palette size");
        return value;
    }

    private static void sample(int[] colors, byte[] pixels, int tileX, int tileZ) {
        int tileSamples = TEXTURE_SIDE >> SAMPLE_SHIFT;
        for (int z = 0; z < tileSamples; z++) {
            for (int x = 0; x < tileSamples; x++) {
                int offset = ((z * 4 + 2) * TEXTURE_SIDE + x * 4 + 2) * 4;
                // The packed texture stores lighting in its fourth byte. An untouched pixel is all zeroes.
                int r = pixels[offset + 1] & 255, g = pixels[offset + 2] & 255, b = pixels[offset + 3] & 255;
                if ((r | g | b | pixels[offset]) != 0) {
                    colors[(tileZ * tileSamples + z) * SIDE + tileX * tileSamples + x] =
                        NavigationMapCache.fade(r << 16 | g << 8 | b);
                }
            }
        }
    }

    private XaeroTerrain() {}
}
