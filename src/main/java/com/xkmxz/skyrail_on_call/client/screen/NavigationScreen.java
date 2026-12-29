package com.xkmxz.skyrail_on_call.client.screen;

import static com.xkmxz.skyrail_on_call.client.screen.ClaimGui.*;

import com.simibubi.create.CreateClient;
import com.xkmxz.skyrail_on_call.server.menu.NavigationMenu;
import com.xkmxz.skyrail_on_call.server.menu.NavigationMenu.Action;
import com.xkmxz.skyrail_on_call.server.menu.NavigationPayload;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.MapColor;
import net.neoforged.neoforge.network.PacketDistributor;

final class NavigationScreen extends AbstractContainerScreen<NavigationMenu> {
    private static final int MAP_WIDTH = 282;
    private static final int MAP_HEIGHT = 198;
    private static final int GOLD = 0xFFF1C46D;
    private static final int MAP_INK = 0xFF303A30;
    private static final int MAP_BACKGROUND = 0xFFE3E1CF;
    private static final int SAMPLE = 4;

    private final java.util.Map<Long, int[]> terrain = new java.util.LinkedHashMap<>(256, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(java.util.Map.Entry<Long, int[]> eldest) {
            return size() > 2048;
        }
    };
    private List<TrackLine> tracks = List.of();

    private record TrackLine(double ax, double az, double bx, double bz) {}

    private final EditBox[] axes = new EditBox[3];
    private final List<CompoundTag> stations = new ArrayList<>();
    private EditBox search;
    private EditBox rename;
    private MetalButton primary;
    private MetalButton call;
    private MetalButton coordinateTab;
    private MetalButton saveName;
    private MetalButton back;
    private MetalButton fit;
    private MetalButton plus;
    private MetalButton minus;
    private CompoundTag previous;
    private boolean coordinates;
    private boolean dragging;
    private boolean fitted;
    private double centerX;
    private double centerZ;
    private double scale = 0.25;
    private float guiScale = 1;
    private float guiX;
    private float guiY;
    private Component localFeedback;
    private int coordinateRevision;
    private int mapTicks;

    NavigationScreen(NavigationMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        imageWidth = 424;
        imageHeight = 263;
    }

    @Override
    protected void init() {
        super.init();
        guiScale = Math.min(2f, Math.min((width - 12f) / imageWidth, (height - 12f) / imageHeight));
        guiX = (width - guiScale * imageWidth) / 2;
        guiY = (height - guiScale * imageHeight) / 2;
        leftPos = 0;
        topPos = 0;
        search = edit(14, 45, 117, "search", 64);
        search.setResponder(value -> stations(menu.snapshot()));
        rename = edit(301, 174, 110, "rename", 64);
        for (int i = 0; i < axes.length; i++) {
            axes[i] = edit(300 + i * 39, 109, 37, new String[]{"X", "Y", "Z"}[i], 9);
            axes[i].setFilter(value -> value.matches("-?[0-9]*"));
            axes[i].setResponder(value -> {
                coordinateRevision++;
                localFeedback = null;
            });
        }
        primary = button(301, 213, 110, "start", AMBER, this::primary);
        call = button(301, 192, 110, "call", METAL, () -> send(Action.CALL));
        coordinateTab = button(308, 12, 83, "coordinates", METAL, () -> {
            coordinates = !coordinates;
            coordinateRevision++;
            localFeedback = null;
            if (coordinates && axes[0].getValue().isEmpty() && minecraft.player != null) {
                var p = minecraft.player.blockPosition();
                axes[0].setValue(Integer.toString(p.getX()));
                axes[1].setValue(Integer.toString(p.getY()));
                axes[2].setValue(Integer.toString(p.getZ()));
            }
            updateControls();
        });
        saveName = button(301, 154, 110, "rename", METAL, () -> {
            var data = new CompoundTag();
            data.putString("Name", rename.getValue());
            send(Action.RENAME, data);
            rename.setValue("");
        });
        back = button(10, 239, 45, "back", METAL, () -> {
            if (menu.mode == NavigationMenu.Mode.SIGN) onClose();
            else send(Action.BACK);
        });
        fit = button(254, 208, 33, "fit", WELL, () -> fit(menu.snapshot()));
        plus = button(264, 171, 23, "+", WELL, () -> zoom(1.35, mapX() + MAP_WIDTH / 2d, mapY() + MAP_HEIGHT / 2d));
        minus = button(264, 189, 23, "−", WELL, () -> zoom(1 / 1.35, mapX() + MAP_WIDTH / 2d, mapY() + MAP_HEIGHT / 2d));
        stations(menu.snapshot());
        updateControls();
    }

    private EditBox edit(int x, int y, int w, String key, int max) {
        var field = new EditBox(font, leftPos + x, topPos + y, w, 14, caption(key));
        field.setMaxLength(max);
        field.setHint(caption(key));
        return addRenderableWidget(field);
    }

    private MetalButton button(int x, int y, int w, String key, int color, Runnable action) {
        return addRenderableWidget(new MetalButton(leftPos + x, topPos + y, w, 16, caption(key), color, action));
    }

    private static Component caption(String key, Object... args) {
        return key.length() == 1 ? Component.literal(key) : Component.translatable("skyrail_on_call.nav." + key, args);
    }

    private Component component(CompoundTag tag, String key) {
        if (!tag.contains(key) || minecraft.level == null) return Component.empty();
        var result = Component.Serializer.fromJson(tag.getString(key), minecraft.level.registryAccess());
        return result == null ? Component.empty() : result;
    }

    private void stations(CompoundTag state) {
        stations.clear();
        var query = search.getValue().toLowerCase(Locale.ROOT).strip();
        for (var tag : state.getList("Stations", 10)) {
            var station = (CompoundTag) tag;
            if (!station.getString("Dimension").equals(state.getString("Dimension"))) continue;
            if (query.isEmpty() || component(station, "Name").getString().toLowerCase(Locale.ROOT).contains(query)
                || BlockPos.of(station.getLong("Track")).toShortString().contains(query)) stations.add(station);
        }
        stations.sort(Comparator.comparing(station -> component(station, "Name").getString()));
    }

    private void updateControls() {
        var state = menu.snapshot();
        boolean active = state.getBoolean("Active");
        boolean sign = menu.mode == NavigationMenu.Mode.SIGN;
        search.setVisible(!coordinates);
        for (var axis : axes) axis.setVisible(coordinates && !active);
        call.visible = sign && !active;
        rename.setVisible(sign && !active && state.getBoolean("Rename") && !state.contains("Target"));
        saveName.visible = rename.isVisible();
        saveName.active = !rename.getValue().isBlank();
        coordinateTab.visible = menu.coordinatesAllowed() && !active;
        coordinateTab.setMessage(caption(coordinates ? "title" : "coordinates"));
        primary.setMessage(caption(active ? "cancel" : coordinates && !coordinatesReady(state) ? "check"
            : sign ? "call_to" : "start"));
        primary.color = active ? WELL : AMBER;
        primary.active = active || coordinates || state.getBoolean("Ready") && state.contains("Selected");
    }

    private void primary() {
        var state = menu.snapshot();
        if (state.getBoolean("Active")) {
            send(Action.CANCEL);
        } else if (coordinates) {
            try {
                var data = new CompoundTag();
                int x = Integer.parseInt(axes[0].getValue());
                int y = Integer.parseInt(axes[1].getValue());
                int z = Integer.parseInt(axes[2].getValue());
                if (Math.abs((long) x) > 30_000_000 || Math.abs((long) z) > 30_000_000 || y < -2048 || y > 2047) {
                    localFeedback = caption("invalid_coordinates");
                    return;
                }
                data.putLong("Pos", new BlockPos(x, y, z).asLong());
                data.putInt("Revision", coordinateRevision);
                localFeedback = null;
                send(coordinatesReady(state) ? Action.START : Action.PREVIEW_COORDINATES, data);
            } catch (NumberFormatException ignored) {
                localFeedback = caption("invalid_coordinates");
                setFocused(axes[0]);
            }
        } else if (state.getBoolean("Ready") && state.contains("Selected")) {
            send(Action.START, state.getCompound("Selected"));
        }
    }

    private boolean coordinatesReady(CompoundTag state) {
        return state.getBoolean("Ready") && state.contains("Revision")
            && state.getInt("Revision") == coordinateRevision;
    }

    private CompoundTag visibleState() {
        var state = menu.snapshot();
        if (state.contains("Phase") || !state.contains("Target")) return state;
        if (coordinates ? state.contains("Revision") && state.getInt("Revision") == coordinateRevision
            : state.contains("Selected")) return state;
        var visible = state.copy();
        for (String key : List.of("Target", "Selected", "Ready", "Parking", "Distance", "Route", "Feedback")) visible.remove(key);
        return visible;
    }

    private void send(Action action) { send(action, new CompoundTag()); }

    private void send(Action action, CompoundTag data) {
        PacketDistributor.sendToServer(new NavigationPayload.Request(menu.containerId, action, data));
    }

    @Override
    protected void containerTick() {
        var state = menu.snapshot();
        if (previous != state) {
            stations(state);
            if (!fitted && state.contains("Center")
                || previous != null && !java.util.Arrays.equals(previous.getLongArray("Route"), state.getLongArray("Route"))) {
                fit(state);
            }
            previous = state;
        }
        if (mapTicks++ % 20 == 0) updateMap(state);
        updateControls();
    }

    private void updateMap(CompoundTag state) {
        var level = minecraft.level;
        if (level == null || !level.dimension().location().toString().equals(state.getString("Dimension"))) return;
        var playerChunk = minecraft.player.chunkPosition();
        int radius = Math.min(32, minecraft.options.getEffectiveRenderDistance());
        var pos = new BlockPos.MutableBlockPos();
        int budget = 32;
        for (int dz = -radius; dz <= radius && budget > 0; dz++) {
            for (int dx = -radius; dx <= radius && budget > 0; dx++) {
                int x = playerChunk.x + dx, z = playerChunk.z + dz;
                var chunk = level.getChunkSource().getChunk(x, z, ChunkStatus.FULL, false);
                long key = ChunkPos.asLong(x, z);
                if (chunk == null || terrain.containsKey(key)) continue;
                int[] colors = new int[16];
                for (int i = 0; i < colors.length; i++) {
                    int bx = x * 16 + (i % 4) * SAMPLE + 2;
                    int bz = z * 16 + (i / 4) * SAMPLE + 2;
                    int y = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, bx & 15, bz & 15);
                    pos.set(bx, y, bz);
                    var color = chunk.getBlockState(pos).getMapColor(level, pos);
                    colors[i] = color == MapColor.NONE ? MAP_BACKGROUND : blendTerrain(color.col);
                }
                terrain.put(key, colors);
                budget--;
            }
        }

        var lines = new ArrayList<TrackLine>();
        for (var graph : CreateClient.RAILWAYS.trackNetworks.values()) {
            for (var location : graph.getNodes()) {
                if (!level.dimension().equals(location.getDimension())) continue;
                for (var edge : graph.getConnectionsFrom(graph.locateNode(location)).values()) {
                    if (edge.isInterDimensional() || edge.node1.getNetId() >= edge.node2.getNetId()) continue;
                    int steps = edge.isTurn() ? 12 : 1;
                    var from = edge.getPosition(graph, 0);
                    for (int i = 1; i <= steps; i++) {
                        var to = edge.getPosition(graph, (double) i / steps);
                        lines.add(new TrackLine(from.x, from.z, to.x, to.z));
                        from = to;
                    }
                }
            }
        }
        tracks = lines;
    }

    private static int blendTerrain(int color) {
        int r = ((MAP_BACKGROUND >> 16 & 255) * 3 + (color >> 16 & 255)) / 4;
        int g = ((MAP_BACKGROUND >> 8 & 255) * 3 + (color >> 8 & 255)) / 4;
        int b = ((MAP_BACKGROUND & 255) * 3 + (color & 255)) / 4;
        return 0xFF000000 | r << 16 | g << 8 | b;
    }

    private int mapX() { return leftPos + 9; }
    private int mapY() { return topPos + 39; }
    private int px(double x) { return (int) Math.round(mapX() + MAP_WIDTH / 2d + (x - centerX) * scale); }
    private int py(double z) { return (int) Math.round(mapY() + MAP_HEIGHT / 2d + (z - centerZ) * scale); }

    private void fit(CompoundTag state) {
        if (!state.contains("Center")) return;
        var center = BlockPos.of(state.getLong("Center"));
        int minX = center.getX(), maxX = minX, minZ = center.getZ(), maxZ = minZ;
        long[] route = state.getLongArray("Route");
        for (var value : route) {
            var point = BlockPos.of(value);
            minX = Math.min(minX, point.getX());
            maxX = Math.max(maxX, point.getX());
            minZ = Math.min(minZ, point.getZ());
            maxZ = Math.max(maxZ, point.getZ());
        }
        if (route.length == 0) {
            for (var station : stations) {
                var point = BlockPos.of(station.getLong("Track"));
                minX = Math.min(minX, point.getX());
                maxX = Math.max(maxX, point.getX());
                minZ = Math.min(minZ, point.getZ());
                maxZ = Math.max(maxZ, point.getZ());
            }
        }
        centerX = (minX + maxX) / 2d;
        centerZ = (minZ + maxZ) / 2d;
        scale = Math.clamp(Math.min(224d / Math.max(1, maxX - minX), 132d / Math.max(1, maxZ - minZ)), 0.000001, 4d);
        fitted = true;
    }

    @Override
    protected void renderBg(GuiGraphics g, float partial, int mouseX, int mouseY) {
        var state = visibleState();
        int x = leftPos, y = topPos;
        panel(g, x, y, imageWidth, imageHeight, 0xFF171511, false);
        panel(g, x + 9, y + 9, 406, 23, 0xFFD0A25D, false);
        text(g, font, caption("title"), x + 16, y + 17, 90, INK);
        text(g, font, component(state, state.contains("Source") ? "Source" : "Train"), x + 108, y + 17, 190, INK);
        text(g, font, Component.literal("Esc"), x + 395, y + 17, 19, INK);
        renderMap(g, state);
        panel(g, x + 296, y + 39, 119, 198, 0xFF282620, true);
        boolean active = state.getBoolean("Active");
        boolean selected = state.contains("Target");
        text(g, font, caption(active ? "journey" : coordinates ? "coordinates" : "review"), x + 302, y + 48, 109, GOLD);
        var destination = destination(state);
        if (selected) {
            text(g, font, destination, x + 302, y + 64, 108, TEXT);
            var point = BlockPos.of(state.getLong("Target"));
            text(g, font, Component.literal(point.toShortString()), x + 302, y + 80, 108, MUTED);
        } else {
            text(g, font, caption(coordinates ? "input" : "choose"), x + 302, y + 65, 108, MUTED);
        }
        if (localFeedback != null || state.contains("Phase") || state.contains("Feedback")) {
            var feedback = localFeedback != null && !state.contains("Phase") ? localFeedback
                : state.contains("Failure") ? component(state, "Failure")
                : state.contains("Phase") ? caption(state.getString("Phase")) : component(state, "Feedback");
            int lineY = coordinates && !active ? 129 : 96;
            for (var line : font.split(feedback, 106)) {
                if (lineY > (coordinates && !active ? 144 : 116)) break;
                g.drawString(font, line, x + 302, y + lineY, state.contains("Failure") || state.getString("Phase").equals("interrupted") ? 0xFFE49F90 : TEXT, false);
                lineY += 10;
            }
        }
        if (state.contains("Parking")) {
            var parking = BlockPos.of(state.getLong("Parking"));
            double distance = state.getDouble("Distance");
            int detailY = coordinates && !active ? 155 : 127;
            text(g, font, caption("parking"), x + 302, y + detailY, 108, MUTED);
            text(g, font, Component.literal(parking.toShortString()), x + 302, y + detailY + 12, 108, TEXT);
            text(g, font, caption("distance", (int) Math.round(distance)), x + 302, y + detailY + 27, 108, TEXT);
            if (active && state.contains("Remaining")) {
                text(g, font, caption("next", destination), x + 302, y + 173, 108, TEXT);
                g.fill(x + 302, y + 192, x + 409, y + 195, 0xFF554D3C);
                int done = (int) (107 * progress(state));
                g.fill(x + 302, y + 192, x + 302 + done, y + 195, GREEN);
            }
        }
        text(g, font, caption("map_hint"), x + 65, y + 244, 224, MUTED);
        text(g, font, caption("legend"), x + 300, y + 244, 110, MUTED);
    }

    private Component destination(CompoundTag state) {
        if (state.getBoolean("Active") && state.contains("Destination")) return component(state, "Destination");
        var selected = state.getCompound("Selected");
        for (var tag : state.getList("Stations", 10)) {
            var station = (CompoundTag) tag;
            if (same(station, selected)) return component(station, "Name");
        }
        return state.contains("Destination") ? component(state, "Destination") : caption("coordinates");
    }

    private void renderMap(GuiGraphics g, CompoundTag state) {
        int x = mapX(), y = mapY();
        g.fill(x, y, x + MAP_WIDTH, y + MAP_HEIGHT, 0xFFE3E1CF);
        g.enableScissor((int) (guiX + x * guiScale), (int) (guiY + y * guiScale),
            (int) (guiX + (x + MAP_WIDTH) * guiScale), (int) (guiY + (y + MAP_HEIGHT) * guiScale));
        boolean localDimension = minecraft.level != null
            && minecraft.level.dimension().location().toString().equals(state.getString("Dimension"));
        for (int row = 0; row < MAP_HEIGHT; row += 4) {
            int bz = (int) Math.floor(centerZ + (row + 2 - MAP_HEIGHT / 2d) / scale);
            for (int col = 0; col < MAP_WIDTH; col += 4) {
                int bx = (int) Math.floor(centerX + (col + 2 - MAP_WIDTH / 2d) / scale);
                int[] tile = localDimension ? terrain.get(ChunkPos.asLong(bx >> 4, bz >> 4)) : null;
                if (tile != null) {
                    g.fill(x + col, y + row, x + col + 4, y + row + 4, tile[(bz & 15) / SAMPLE * 4 + (bx & 15) / SAMPLE]);
                }
            }
        }
        for (int col = 0; col < MAP_WIDTH; col += 16) g.fill(x + col, y, x + col + 1, y + MAP_HEIGHT, 0x10FFFFFF);
        for (int row = 0; row < MAP_HEIGHT; row += 16) g.fill(x, y + row, x + MAP_WIDTH, y + row + 1, 0x10FFFFFF);
        if (localDimension) {
            for (var track : tracks) line(g, px(track.ax), py(track.az), px(track.bx), py(track.bz), 1, 0xFFA2A296);
        }
        long[] route = state.getLongArray("Route");
        drawRoute(g, route, state);
        var origin = state.getCompound("Origin");
        var selected = state.getCompound("Selected");
        for (var station : stations) {
            var point = BlockPos.of(station.getLong("Track"));
            marker(g, point, component(station, "Name"), same(station, selected) ? GOLD
                : same(station, origin) ? 0xFF9BC8AB : station.getBoolean("Available") ? 0xFFF0EAD7 : 0xFF8E9186);
        }
        if (state.contains("Target") && !state.contains("Selected")) {
            marker(g, BlockPos.of(state.getLong(state.contains("Parking") ? "Parking" : "Target")), destination(state), GOLD);
        }
        if (state.contains("Vehicle")) {
            var point = BlockPos.of(state.getLong("Vehicle"));
            int vx = px(point.getX()), vy = py(point.getZ());
            g.fill(vx - 4, vy - 4, vx + 5, vy + 5, MAP_INK);
            g.fill(vx - 2, vy - 2, vx + 3, vy + 2, 0xFFFFE8A4);
        }
        int blocks = Math.max(1, (int) Math.round(32 / scale));
        g.fill(x + 6, y + 181, x + 86, y + 195, 0xFFF1EBD7);
        g.fill(x + 10, y + 190, x + 42, y + 191, MAP_INK);
        text(g, font, caption("scale", blocks), x + 46, y + 184, 68, MAP_INK);
        g.disableScissor();
    }

    private void marker(GuiGraphics g, BlockPos point, Component name, int color) {
        int x = px(point.getX()), y = py(point.getZ());
        if (x < mapX() || x > mapX() + MAP_WIDTH || y < mapY() || y > mapY() + MAP_HEIGHT) return;
        int width = Math.min(75, font.width(name));
        g.fill(x - 4, y - 4, x + 5, y + 5, MAP_INK);
        g.fill(x - 2, y - 2, x + 3, y + 3, color);
        int lx = Math.clamp(x + 6, mapX() + 3, mapX() + MAP_WIDTH - width - 4);
        g.fill(lx - 1, y - 6, lx + width + 2, y + 5, 0xFFF2EBD8);
        text(g, font, name, lx, y - 4, width, MAP_INK);
    }

    private static double progress(CompoundTag state) {
        double total = state.getDouble("Distance");
        return total <= 0 ? 0 : Math.clamp(1 - state.getDouble("Remaining") / total, 0, 1);
    }

    private void drawRoute(GuiGraphics g, long[] route, CompoundTag state) {
        if (route.length < 2) return;
        double total = 0;
        for (int i = 1; i < route.length; i++) total += Math.sqrt(BlockPos.of(route[i]).distSqr(BlockPos.of(route[i - 1])));
        double completed = state.getString("Phase").equals("arrived") ? total
            : state.contains("Remaining") ? progress(state) * total : 0;
        for (int i = 1; i < route.length; i++) {
            var a = BlockPos.of(route[i - 1]);
            var b = BlockPos.of(route[i]);
            double length = Math.sqrt(a.distSqr(b));
            int ax = px(a.getX()), ay = py(a.getZ()), bx = px(b.getX()), by = py(b.getZ());
            line(g, ax, ay, bx, by, 4, 0xFF624E31);
            line(g, ax, ay, bx, by, 2, GOLD);
            if (completed > 0 && length > 0) {
                double fraction = Math.min(1, completed / length);
                line(g, ax, ay, (int) Math.round(ax + (bx - ax) * fraction),
                    (int) Math.round(ay + (by - ay) * fraction), 2, 0xFF79975F);
            }
            completed -= length;
        }
    }

    private void line(GuiGraphics g, int ax, int ay, int bx, int by, int size, int color) {
        if (Math.max(ax, bx) < mapX() || Math.min(ax, bx) > mapX() + MAP_WIDTH
            || Math.max(ay, by) < mapY() || Math.min(ay, by) > mapY() + MAP_HEIGHT) return;
        int steps = Math.max(Math.abs(bx - ax), Math.abs(by - ay));
        if (steps > 1200) {
            double dx = (double) bx - ax, dy = (double) by - ay;
            double from = 0, to = 1;
            if (dx != 0) {
                double a = (mapX() - 4d - ax) / dx, b = (mapX() + MAP_WIDTH + 4d - ax) / dx;
                from = Math.max(from, Math.min(a, b)); to = Math.min(to, Math.max(a, b));
            }
            if (dy != 0) {
                double a = (mapY() - 4d - ay) / dy, b = (mapY() + MAP_HEIGHT + 4d - ay) / dy;
                from = Math.max(from, Math.min(a, b)); to = Math.min(to, Math.max(a, b));
            }
            if (from > to) return;
            bx = (int) Math.round(ax + dx * to); by = (int) Math.round(ay + dy * to);
            ax = (int) Math.round(ax + dx * from); ay = (int) Math.round(ay + dy * from);
            steps = Math.max(Math.abs(bx - ax), Math.abs(by - ay));
        }
        for (int i = 0; i <= steps; i++) {
            double t = steps == 0 ? 0 : (double) i / steps;
            int x = (int) Math.round(ax + (bx - ax) * t), y = (int) Math.round(ay + (by - ay) * t);
            g.fill(x - size / 2, y - size / 2, x + (size + 1) / 2, y + (size + 1) / 2, color);
        }
    }

    private static boolean same(CompoundTag a, CompoundTag b) {
        return b.contains("Pos") && a.getLong("Pos") == b.getLong("Pos")
            && a.getString("Dimension").equals(b.getString("Dimension"));
    }

    private boolean inMap(double x, double y) {
        return x >= mapX() && x < mapX() + MAP_WIDTH && y >= mapY() && y < mapY() + MAP_HEIGHT;
    }

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        x = (x - guiX) / guiScale;
        y = (y - guiY) / guiScale;
        if (super.mouseClicked(x, y, button)) return true;
        if (button != 0 || !inMap(x, y)) return false;
        if (!coordinates && !menu.snapshot().getBoolean("Active")) {
            for (var station : stations) {
                var p = BlockPos.of(station.getLong("Track"));
                var name = component(station, "Name");
                if (y >= py(p.getZ()) - 6 && y <= py(p.getZ()) + 6 && x >= px(p.getX()) - 5
                    && x <= px(p.getX()) + 6 + Math.min(75, font.width(name))) {
                    if (station.getBoolean("Available")) {
                        var data = new CompoundTag();
                        data.putLong("Pos", station.getLong("Pos"));
                        data.putString("Dimension", station.getString("Dimension"));
                        send(Action.PREVIEW_STATION, data);
                    }
                    return true;
                }
            }
        }
        dragging = true;
        return true;
    }

    @Override
    public boolean mouseDragged(double x, double y, int button, double dx, double dy) {
        x = (x - guiX) / guiScale;
        y = (y - guiY) / guiScale;
        dx /= guiScale;
        dy /= guiScale;
        if (!dragging) return super.mouseDragged(x, y, button, dx, dy);
        centerX -= dx / scale;
        centerZ -= dy / scale;
        return true;
    }

    @Override
    public boolean mouseReleased(double x, double y, int button) {
        dragging = false;
        return super.mouseReleased((x - guiX) / guiScale, (y - guiY) / guiScale, button);
    }

    @Override
    public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        x = (x - guiX) / guiScale;
        y = (y - guiY) / guiScale;
        if (!inMap(x, y)) return super.mouseScrolled(x, y, horizontal, vertical);
        zoom(Math.pow(1.25, vertical), x, y);
        return true;
    }

    private void zoom(double factor, double x, double y) {
        double old = scale;
        scale = Math.clamp(scale * factor, 0.000001, 12);
        centerX += (x - mapX() - MAP_WIDTH / 2d) * (1 / old - 1 / scale);
        centerZ += (y - mapY() - MAP_HEIGHT / 2d) * (1 / old - 1 / scale);
    }

    @Override
    public void renderBackground(GuiGraphics g, int x, int y, float partial) {
        renderBg(g, partial, x, y);
    }

    @Override protected void renderLabels(GuiGraphics g, int x, int y) {}

    @Override
    public void render(GuiGraphics g, int x, int y, float partial) {
        renderTransparentBackground(g);
        g.pose().pushPose();
        g.pose().translate(guiX, guiY, 0);
        g.pose().scale(guiScale, guiScale, 1);
        super.render(g, (int) ((x - guiX) / guiScale), (int) ((y - guiY) / guiScale), partial);
        g.pose().popPose();
    }
}
