package com.xkmxz.skyrail_on_call.client.screen;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.logging.LogUtils;
import com.xkmxz.skyrail_on_call.config.CacheDirectories;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.storage.LevelResource;

final class NavigationMapCache {
    static final int BACKGROUND = 0xFFE3E1CF;
    private static final int FORMAT = 0x534B0001;
    private static final int SIDE = XaeroTerrain.SIDE;
    private static final int REGION_SHIFT = XaeroTerrain.REGION_SHIFT;
    private static final int SAMPLE_SHIFT = XaeroTerrain.SAMPLE_SHIFT;
    private static final ExecutorService IO = Executors.newSingleThreadExecutor(task -> {
        var thread = new Thread(task, "Skyrail map cache");
        thread.setDaemon(true);
        return thread;
    });
    private static final NavigationMapCache INSTANCE = new NavigationMapCache();

    private record Scope(Path source, Path disk, Path legacy) {}
    private record Region(int x, int z) {}
    private record Tile(int[] pixels, long sourceTime, long checkedAt) {}
    private record View(double x, double z, double scale, int width, int height, int revision) {}

    private final Map<Region, Tile> tiles = lru(160);
    private final Map<Region, CompletableFuture<Tile>> pending = new LinkedHashMap<>();
    private final Map<Long, int[]> live = lru(4096);
    private ClientLevel level;
    private Scope scope;
    private int revision;
    private View view;
    private DynamicTexture texture;
    private ResourceLocation textureId;

    static NavigationMapCache get() { return INSTANCE; }

    private static <K, V> Map<K, V> lru(int limit) {
        return new LinkedHashMap<>(16, 0.75f, true) {
            @Override protected boolean removeEldestEntry(Map.Entry<K, V> eldest) {
                return size() > limit;
            }
        };
    }

    void update(Minecraft minecraft, boolean sample) {
        var current = minecraft.level;
        boolean singleplayer = minecraft.getSingleplayerServer() != null;
        Scope next = current == null ? null : resolveScope(worldDirectory(minecraft, current), singleplayer,
            current.dimension().location().toString(), XaeroTerrain.session(current, !singleplayer));
        boolean changed = level != current || !Objects.equals(scope, next);
        if (changed) {
            pending.values().forEach(task -> task.cancel(false));
            pending.clear();
            if (!singleplayer || level != current || scope == null || next == null
                || !Objects.equals(scope.disk, next.disk)) {
                tiles.clear();
                live.clear();
            } else {
                tiles.replaceAll((region, tile) -> new Tile(tile.pixels, tile.sourceTime, 0));
            }
            level = current;
            scope = next;
            revision++;
        }
        if (current == null || minecraft.player == null) return;
        var done = pending.entrySet().iterator();
        while (done.hasNext()) {
            var entry = done.next();
            if (!entry.getValue().isDone()) continue;
            var tile = entry.getValue().getNow(null);
            if (tile != null) {
                var previous = tiles.put(entry.getKey(), tile);
                if (previous == null ? tile.pixels != null : previous.pixels != tile.pixels) revision++;
            }
            done.remove();
        }
        if (sample || changed) sampleLoaded(minecraft);
    }

    private static Scope resolveScope(Path world, boolean singleplayer, String dimension, XaeroTerrain.Session xaero) {
        if (world == null || !singleplayer && xaero == null) return null;
        String subworld = singleplayer ? "" : xaero.subworld();
        Path disk = world.resolve(cacheId(subworld));
        Path source = xaero == null ? null : xaero.directory();
        Path legacy = source == null ? null : CacheDirectories.map().resolve(cacheId(source + "\n" + dimension));
        return new Scope(source, disk, legacy);
    }

    private static Path worldDirectory(Minecraft minecraft, ClientLevel level) {
        var server = minecraft.getSingleplayerServer();
        String world;
        if (server != null) {
            world = "save\n" + server.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize();
        } else if (minecraft.getCurrentServer() != null) {
            var address = ServerAddress.parseString(minecraft.getCurrentServer().ip.strip());
            world = "server\n" + address.getHost().toLowerCase(Locale.ROOT) + "\n" + address.getPort();
        } else {
            return null;
        }
        return CacheDirectories.map().resolve(cacheId(world)).resolve(cacheId(level.dimension().location().toString()));
    }

    private static String cacheId(String value) {
        return UUID.nameUUIDFromBytes(value.getBytes(StandardCharsets.UTF_8)).toString();
    }

    private void sampleLoaded(Minecraft minecraft) {
        var player = minecraft.player.chunkPosition();
        int radius = Math.min(16, minecraft.options.getEffectiveRenderDistance());
        var pos = new BlockPos.MutableBlockPos();
        int budget = 48;
        for (int ring = 0; ring <= radius && budget > 0; ring++) {
            for (int dz = -ring; dz <= ring && budget > 0; dz++) {
                for (int dx = -ring; dx <= ring && budget > 0; dx++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != ring) continue;
                    int x = player.x + dx, z = player.z + dz;
                    long key = ChunkPos.asLong(x, z);
                    if (live.containsKey(key)) continue;
                    var chunk = level.getChunkSource().getChunk(x, z, ChunkStatus.FULL, false);
                    if (chunk == null) continue;
                    int[] pixels = new int[16];
                    for (int i = 0; i < pixels.length; i++) {
                        int bx = (i % 4) * 4 + 2;
                        int bz = (i / 4) * 4 + 2;
                        var color = chunk.getBlockState(pos.set(x * 16 + bx,
                            chunk.getHeight(Heightmap.Types.WORLD_SURFACE, bx, bz), z * 16 + bz)).getMapColor(level, pos);
                        pixels[i] = color == MapColor.NONE ? 0 : fade(color.col);
                    }
                    live.put(key, pixels);
                    revision++;
                    budget--;
                }
            }
        }
    }

    ResourceLocation texture(Minecraft minecraft, double cx, double cz, double scale,
                             int width, int height) {
        if (level != minecraft.level) update(minecraft, true);
        if (scope != null) requestVisible(cx, cz, scale, width, height);
        var next = new View(cx, cz, scale, width, height, revision);
        if (next.equals(view)) return textureId;
        if (texture == null) {
            texture = new DynamicTexture(new NativeImage(width, height, false));
            textureId = minecraft.getTextureManager().register("skyrail_navigation_map", texture);
        }
        var image = texture.getPixels();
        for (int y = 0; y < height; y += 2) {
            int bz = (int) Math.floor(cz + (y + 1 - height / 2d) / scale);
            for (int x = 0; x < width; x += 2) {
                int bx = (int) Math.floor(cx + (x + 1 - width / 2d) / scale);
                int color = color(bx, bz);
                for (int sy = y; sy < Math.min(y + 2, height); sy++) {
                    for (int sx = x; sx < Math.min(x + 2, width); sx++) {
                        int pixel = (sx % 16 == 0 || sy % 16 == 0) ? lighten(color) : color;
                        image.setPixelRGBA(sx, sy, 0xFF000000 | (pixel & 255) << 16 | pixel & 0xFF00 | (pixel >> 16 & 255));
                    }
                }
            }
        }
        texture.upload();
        view = next;
        return textureId;
    }

    private void requestVisible(double x, double z, double scale, int width, int height) {
        int rx = (int) Math.floor(x) >> REGION_SHIFT, rz = (int) Math.floor(z) >> REGION_SHIFT;
        int minX = (int) Math.floor(x - width / (2 * scale)) >> REGION_SHIFT;
        int maxX = (int) Math.floor(x + width / (2 * scale)) >> REGION_SHIFT;
        int minZ = (int) Math.floor(z - height / (2 * scale)) >> REGION_SHIFT;
        int maxZ = (int) Math.floor(z + height / (2 * scale)) >> REGION_SHIFT;
        long now = System.currentTimeMillis();
        Scope requested = scope;
        for (int ring = 0; ring <= 5 && pending.size() < 8; ring++) {
            for (int X = Math.max(minX, rx - ring); X <= Math.min(maxX, rx + ring) && pending.size() < 8; X++) {
                for (int Z = Math.max(minZ, rz - ring); Z <= Math.min(maxZ, rz + ring) && pending.size() < 8; Z++) {
                    if (Math.max(Math.abs(X - rx), Math.abs(Z - rz)) != ring) continue;
                    var key = new Region(X, Z);
                    var previous = tiles.get(key);
                    if (pending.containsKey(key) || previous != null && now - previous.checkedAt < 30_000) continue;
                    pending.put(key, CompletableFuture.supplyAsync(() -> load(requested, key, previous), IO));
                }
            }
        }
    }

    private int color(int x, int z) {
        int[] chunk = live.get(ChunkPos.asLong(x >> 4, z >> 4));
        if (chunk != null) {
            int color = chunk[(z & 15) / 4 * 4 + (x & 15) / 4];
            if (color != 0) return color;
        }
        var tile = tiles.get(new Region(x >> REGION_SHIFT, z >> REGION_SHIFT));
        if (tile != null && tile.pixels != null) {
            int value = tile.pixels[((z >> SAMPLE_SHIFT) & (SIDE - 1)) * SIDE + ((x >> SAMPLE_SHIFT) & (SIDE - 1))];
            if (value != 0) return value;
        }
        return BACKGROUND;
    }

    private static Tile load(Scope scope, Region region, Tile previous) {
        String name = region.x + "_" + region.z;
        Path source = scope.source == null ? null : scope.source.resolve(name + ".xwmc");
        Path disk = scope.disk == null ? null : scope.disk.resolve(name + ".bin");
        if (source != null && !Files.isRegularFile(source)) {
            String cacheVersion = scope.source.getFileName().toString().substring("cache_".length());
            source = scope.source.getParent().resolve("cache").resolve(cacheVersion).resolve(name + ".xwmc");
        }
        long now = System.currentTimeMillis();
        Tile cached = previous;
        if (cached == null || cached.pixels == null) {
            cached = readTile(disk, now);
            if (cached == null && scope.legacy != null) {
                cached = readTile(scope.legacy.resolve(name + ".bin"), now);
                if (cached != null) saveTile(disk, cached);
            }
        }
        try {
            if (source != null && Files.isRegularFile(source)) {
                long stamp = Files.getLastModifiedTime(source).toMillis();
                if (cached != null && cached.sourceTime == stamp) return new Tile(cached.pixels, stamp, now);
                int[] pixels = XaeroTerrain.read(source);
                if (pixels != null) {
                    var refreshed = new Tile(pixels, stamp, now);
                    saveTile(disk, refreshed);
                    return refreshed;
                }
            }
        } catch (IOException | RuntimeException error) {
            LogUtils.getLogger().debug("Could not import Xaero terrain {}", source, error);
        }
        return cached == null ? new Tile(null, 0, now) : new Tile(cached.pixels, cached.sourceTime, now);
    }

    private static Tile readTile(Path disk, long now) {
        if (disk == null || !Files.isRegularFile(disk)) return null;
        try (var input = new DataInputStream(new java.io.BufferedInputStream(Files.newInputStream(disk)))) {
            if (input.readInt() != FORMAT) return null;
            long stamp = input.readLong();
            int[] pixels = new int[SIDE * SIDE];
            for (int i = 0; i < pixels.length; i++) pixels[i] = input.readInt();
            return new Tile(pixels, stamp, now);
        } catch (IOException ignored) {
            return null;
        }
    }

    private static void saveTile(Path disk, Tile tile) {
        if (disk == null) return;
        try {
            save(disk, tile.sourceTime, tile.pixels);
        } catch (IOException error) {
            LogUtils.getLogger().debug("Could not persist navigation terrain {}", disk, error);
        }
    }

    private static void save(Path disk, long stamp, int[] pixels) throws IOException {
        Files.createDirectories(disk.getParent());
        Path temp = Files.createTempFile(disk.getParent(), "terrain-", ".tmp");
        try {
            try (var out = new DataOutputStream(new java.io.BufferedOutputStream(Files.newOutputStream(temp)))) {
                out.writeInt(FORMAT);
                out.writeLong(stamp);
                for (int pixel : pixels) out.writeInt(pixel);
            }
            Files.move(temp, disk, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    static int fade(int color) {
        int r = ((BACKGROUND >> 16 & 255) * 3 + (color >> 16 & 255)) / 4;
        int g = ((BACKGROUND >> 8 & 255) * 3 + (color >> 8 & 255)) / 4;
        int b = ((BACKGROUND & 255) * 3 + (color & 255)) / 4;
        return 0xFF000000 | r << 16 | g << 8 | b;
    }

    private static int lighten(int color) {
        return 0xFF000000 | (((color & 0x00F0F0F0) >> 4) * 15 + 0x000F0F0F);
    }
}
