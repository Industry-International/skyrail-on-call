package com.xkmxz.skyrail_on_call.client.screen;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.logging.LogUtils;
import com.xkmxz.skyrail_on_call.server.train.cache.MemoryCache.Stats;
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
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.Executors;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.storage.LevelResource;

final class NavigationMapCache {
    private static final int MAX_TILES = 160;
    private static final int BACKGROUND = 0xFFE3E1CF;
    private static final int FORMAT = 0x534B0001;
    private static final int SIDE = XaeroTerrain.SIDE;
    private static final int REGION_SHIFT = XaeroTerrain.REGION_SHIFT;
    private static final int SAMPLE_SHIFT = XaeroTerrain.SAMPLE_SHIFT;
    private static final ExecutorService IO = Executors.newSingleThreadExecutor(task -> {
        var thread = new Thread(task, "Skyrail map cache");
        thread.setDaemon(true);
        return thread;
    });
    private long hits;
    private long misses;
    private long evictions;
    private long invalidations;

    private record Scope(Path source, Path disk, Path legacy) {}
    private record Region(int x, int z) {}
    private record Tile(int[] pixels, long sourceTime, long checkedAt) {}
    private record View(double x, double z, double scale, int width, int height, int revision) {}

    private final Map<Region, Tile> tiles = tileCache();
    private final Map<Region, CompletableFuture<Tile>> pending = new LinkedHashMap<>();
    private ClientLevel level;
    private Scope scope;
    private int revision;
    private View view;
    private DynamicTexture texture;
    private ResourceLocation textureId;

    static NavigationMapCache get() { return ClientCaches.current().map; }

    Stats stats() {
        return new Stats(tiles.size(), tiles.size(), MAX_TILES, hits, misses, evictions, invalidations);
    }

    int queued() {
        return (int) pending.values().stream().filter(task -> !task.isDone()).count();
    }

    private AtomicBoolean valid = new AtomicBoolean(true);

    void unload(ClientLevel unloaded) {
        if (unloaded == level) clear();
    }

    private void cancelLoads() {
        valid.set(false);
        valid = new AtomicBoolean(true);
        pending.values().forEach(task -> task.cancel(false));
        pending.clear();
    }

    void clear() {
        cancelLoads();
        invalidations += tiles.size();
        tiles.clear();
        if (texture != null) Minecraft.getInstance().getTextureManager().release(textureId);
        texture = null;
        textureId = null;
        view = null;
        scope = null;
        level = null;
    }

    private Map<Region, Tile> tileCache() {
        return new LinkedHashMap<>(16, 0.75f, true) {
            @Override protected boolean removeEldestEntry(Map.Entry<Region, Tile> eldest) {
                if (size() <= MAX_TILES) return false;
                evictions++;
                return true;
            }
        };
    }

    void update(Minecraft minecraft) {
        if (!XaeroTerrain.isInstalled()) return;
        var current = minecraft.level;
        boolean singleplayer = minecraft.getSingleplayerServer() != null;
        Scope next = current == null ? null : resolveScope(worldDirectory(minecraft, current), singleplayer,
            current.dimension().location().toString(), XaeroTerrain.session(current, !singleplayer));
        boolean changed = level != current || !Objects.equals(scope, next);
        if (changed) {
            if (!singleplayer || level != current || scope == null || next == null
                || !Objects.equals(scope.disk, next.disk)) {
                clear();
            } else {
                cancelLoads();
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

    ResourceLocation texture(Minecraft minecraft, double cx, double cz, double scale,
                             int width, int height) {
        if (level != minecraft.level) update(minecraft);
        if (scope == null) return null;
        requestVisible(cx, cz, scale, width, height);
        var next = new View(cx, cz, scale, width, height, revision);
        var image = texture == null ? null : texture.getPixels();
        if (image != null && next.equals(view)) return textureId;
        if (tiles.values().stream().noneMatch(tile -> tile.pixels != null)) return null;
        if (image == null || image.getWidth() != width || image.getHeight() != height) {
            if (texture != null) minecraft.getTextureManager().release(textureId);
            view = null;
            image = new NativeImage(width, height, false);
            texture = new DynamicTexture(image);
            textureId = minecraft.getTextureManager().register("skyrail_navigation_map", texture);
        }
        for (int y = 0; y < height; y += 2) {
            int bz = (int) Math.floor(cz + (y + 1 - height / 2d) / scale);
            for (int x = 0; x < width; x += 2) {
                int bx = (int) Math.floor(cx + (x + 1 - width / 2d) / scale);
                int color = color(bx, bz);
                for (int sy = y; sy < Math.min(y + 2, height); sy++) {
                    for (int sx = x; sx < Math.min(x + 2, width); sx++) {
                        image.setPixelRGBA(sx, sy, color == 0 ? 0
                            : 0xFF000000 | (color & 255) << 16 | color & 0xFF00 | (color >> 16 & 255));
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
        var session = valid;
        for (int ring = 0; ring <= 5 && pending.size() < 8; ring++) {
            for (int X = Math.max(minX, rx - ring); X <= Math.min(maxX, rx + ring) && pending.size() < 8; X++) {
                for (int Z = Math.max(minZ, rz - ring); Z <= Math.min(maxZ, rz + ring) && pending.size() < 8; Z++) {
                    if (Math.max(Math.abs(X - rx), Math.abs(Z - rz)) != ring) continue;
                    var key = new Region(X, Z);
                    var previous = tiles.get(key);
                    if (pending.containsKey(key)) continue;
                    if (previous != null && now - previous.checkedAt < 30_000) {
                        if (previous.pixels != null) hits++;
                        continue;
                    }
                    misses++;
                    pending.put(key, CompletableFuture.supplyAsync(() -> load(requested, key, previous, session), IO));
                }
            }
        }
    }

    private int color(int x, int z) {
        var tile = tiles.get(new Region(x >> REGION_SHIFT, z >> REGION_SHIFT));
        if (tile != null && tile.pixels != null) {
            return tile.pixels[((z >> SAMPLE_SHIFT) & (SIDE - 1)) * SIDE + ((x >> SAMPLE_SHIFT) & (SIDE - 1))];
        }
        return 0;
    }

    private static Tile load(Scope scope, Region region, Tile previous, AtomicBoolean session) {
        if (!session.get()) return null;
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
                if (cached != null) saveTile(disk, cached, session);
            }
        }
        try {
            if (source != null && Files.isRegularFile(source)) {
                long stamp = Files.getLastModifiedTime(source).toMillis();
                if (cached != null && cached.sourceTime == stamp) return new Tile(cached.pixels, stamp, now);
                int[] pixels = XaeroTerrain.read(source);
                if (pixels != null) {
                    var refreshed = new Tile(pixels, stamp, now);
                    saveTile(disk, refreshed, session);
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

    private static void saveTile(Path disk, Tile tile, AtomicBoolean session) {
        if (disk == null) return;
        try {
            save(disk, tile.sourceTime, tile.pixels, session);
        } catch (IOException error) {
            LogUtils.getLogger().debug("Could not persist navigation terrain {}", disk, error);
        }
    }

    private static void save(Path disk, long stamp, int[] pixels, AtomicBoolean session) throws IOException {
        Files.createDirectories(disk.getParent());
        Path temp = Files.createTempFile(disk.getParent(), "terrain-", ".tmp");
        try {
            try (var out = new DataOutputStream(new java.io.BufferedOutputStream(Files.newOutputStream(temp)))) {
                out.writeInt(FORMAT);
                out.writeLong(stamp);
                for (int pixel : pixels) out.writeInt(pixel);
            }
            if (!session.get()) return;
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

}
