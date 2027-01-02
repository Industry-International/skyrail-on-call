package com.xkmxz.skyrail_on_call.client.screen;

import static com.xkmxz.skyrail_on_call.client.screen.MemoryPanel.center;
import static com.xkmxz.skyrail_on_call.client.screen.PerformanceScreen.label;

import com.xkmxz.skyrail_on_call.server.train.cache.MemoryCache.Stats;
import com.xkmxz.skyrail_on_call.server.train.network.CachePayload;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

final class CachePanel {
    static final List<String> TABS = List.of("overview", "routes", "disk", "async", "client");
    private static final List<String> SERVER = List.of("approaches", "geometryKiB", "preview", "templates");
    private static final List<String> CLIENT = List.of("map", "monitor");
    private static final List<String> HEADERS = List.of("module", "entries", "hits", "misses", "evictions", "invalid", "capacity");
    private static final int[] COLUMNS = {24, 194, 284, 376, 468, 550, 638, 836};
    private static final int TEXT = 0xfff4ebdc;
    private static final int MUTED = 0xffabb8bd;
    private static final int TEAL = 0xff63dfc7;
    private static final int AMBER = 0xffffc467;
    final boolean available;
    int tab;
    CachePayload.State state;

    CachePanel() {
        var connection = Minecraft.getInstance().getConnection();
        available = connection != null && connection.hasChannel(CachePayload.Request.TYPE)
            && connection.hasChannel(CachePayload.State.TYPE);
        if (!available) tab = 4;
    }

    boolean local() {
        return tab == 4;
    }

    static Component text(String key) {
        return label("cache." + key);
    }

    private static String number(long value) {
        return value < 0 ? "—" : Long.toString(value);
    }

    private static String rate(long hits, long misses) {
        return hits + misses <= 0 ? "—" : String.format(Locale.ROOT, "%.1f%%", 100.0 * hits / (hits + misses));
    }

    void draw(GuiGraphics g, Font font, boolean stale) {
        g.fill(0, 0, 860, 520, 0xff181e23);
        g.fill(0, 0, 860, 58, 0xff303a40);
        center(g, font, text("title"), 8, 17, 156, 2.1f, AMBER);
        for (int i = 0; i < TABS.size(); i++) {
            int x = 172 + i * 116;
            if (tab == i) {
                g.fill(x, 10, x + 110, 48, 0xff40545a);
                g.fill(x, 46, x + 110, 48, TEAL);
            }
            center(g, font, text(TABS.get(i)), x, 20, 110, 1.7f, tab == i ? TEAL : TEXT);
        }
        center(g, font, label("back"), 756, 20, 88, 1.7f, TEXT);
        button(g, font, "manage", 680, 160);
        if (local()) {
            button(g, font, "clearMap", 20, 200);
            button(g, font, "clearMonitor", 230, 220);
        } else {
            button(g, font, "refresh", 560, 110);
            if (!available || state == null || !state.allowed()) {
                String key = !available ? "cache.unsupported" : stale ? "timeout"
                    : state == null ? "cache.waiting" : "cache.denied";
                center(g, font, label(key), 20, 244, 820, 1.8f, MUTED);
                return;
            }
        }

        var modules = local() ? ClientCaches.current().snapshot() : state.modules();
        Map<String, Long> values = local() ? Map.of() : state.metrics();
        long hits = 0, misses = 0, entries = 0;
        for (var stats : modules.values()) {
            hits += stats.hits();
            misses += stats.misses();
            entries += Math.max(0, stats.entries());
        }
        String memoryRate = rate(hits, misses);
        String diskRate = rate(values.getOrDefault("diskHits", 0L), values.getOrDefault("diskMisses", 0L));
        if (local()) {
            var map = modules.get("map");
            var monitor = modules.get("monitor");
            memoryRate = rate(map.hits(), map.misses());
            diskRate = rate(monitor.hits(), monitor.misses());
        }
        card(g, font, 0, local() ? "mapRate" : "memoryRate", memoryRate);
        card(g, font, 1, local() ? "monitorRate" : "diskRate", diskRate);
        card(g, font, 2, "entries", number(entries));
        card(g, font, 3, local() ? "pending" : "queued",
            number(local() ? ClientCaches.current().queued() : values.getOrDefault("queued", -1L)));

        if (tab == 0 || local()) table(g, font, modules);
        else {
            var keys = switch (tab) {
                case 1 -> List.of("searched", "shared", "restored", "fallback", "reused", "adopted", "warming", "warmed", "paused", "warmRestored", "warmFallback", "carJoins");
                case 2 -> List.of("diskHits", "diskMisses", "saved", "errors", "expired", "removed",
                    "carHits", "carMisses", "carSaved", "carRemoved", "callRate", "rerouteRate", "warmRate", "geometryRate");
                default -> List.of("reads", "writes", "active", "merged", "dropped", "promoted", "batches",
                    "waitUs", "readUs", "writeUs", "carWaitUs", "carReadUs", "carWriteUs", "carMergedWrites", "carOverruns", "carMaxOverUs");
            };
            int height = 232 / Math.ceilDiv(keys.size(), 2);
            for (int i = 0; i < keys.size(); i++) {
                int x = 20 + i % 2 * 414;
                int y = 165 + i / 2 * height;
                int baseline = y + (height - 17) / 2;
                String key = keys.get(i);
                g.fill(x, y, x + 406, y + height - 2, 0xff273139);
                ConfigScreen.drawText(g, font, text(key), x + 14, baseline, 248, TEXT, 1.6f, false);
                String value = number(values.getOrDefault(key, -1L));
                if (key.endsWith("Rate")) {
                    String source = key.substring(0, key.length() - 4);
                    value = rate(values.getOrDefault(source + "Hits", 0L), values.getOrDefault(source + "Misses", 0L));
                }
                center(g, font, Component.literal(value), x + 262, baseline, 140, 1.7f, TEAL);
            }
        }
        if (tab == 2) {
            center(g, font, label("cache.usage", number(values.getOrDefault("routeKiB", -1L)),
                number(values.getOrDefault("carKiB", -1L)), number(values.getOrDefault("scanned", -1L)),
                number(values.getOrDefault("directories", -1L))), 20, 410, 820, 1.55f, MUTED);
        } else if (!local()) {
            center(g, font, label("cache.ecs", values.get("bodies"), values.get("signals"), values.get("traffic")),
                20, 410, 820, 1.6f, MUTED);
        }
        if (!local()) {
            center(g, font, stale ? label("cache.stale") : text("interval"), 20, 470, 530, 1.5f, stale ? AMBER : MUTED);
        }
    }

    private void table(GuiGraphics g, Font font, Map<String, Stats> modules) {
        var names = local() ? CLIENT : SERVER;
        for (int row = 0; row <= names.size(); row++) {
            int y = 165 + row * 44;
            g.fill(20, y, 840, y + 42, row == 0 ? 0xff39464f : row % 2 == 0 ? 0xff232c33 : 0xff29343b);
            if (row == 0) {
                for (int i = 0; i < HEADERS.size(); i++) cell(g, font, text(HEADERS.get(i)), i, y, MUTED);
                continue;
            }
            var name = names.get(row - 1);
            var item = modules.get(name);
            cell(g, font, text(name), 0, y, TEXT);
            if (item == null) continue;
            var cells = List.of(number(item.entries()), number(item.hits()), number(item.misses()),
                number(item.evictions()), number(item.invalidations()), number(item.weight()) + " / " + item.capacity()
                + (name.equals("geometryKiB") ? " KiB" : ""));
            for (int i = 0; i < cells.size(); i++)
                cell(g, font, Component.literal(cells.get(i)), i + 1, y, i == 1 ? TEAL : TEXT);
        }
    }

    private static void cell(GuiGraphics g, Font font, Component value, int col, int y, int color) {
        center(g, font, value, COLUMNS[col], y + 12, COLUMNS[col + 1] - COLUMNS[col], 1.55f, color);
    }

    private static void card(GuiGraphics g, Font font, int index, String key, String value) {
        int x = 20 + index * 206;
        g.fill(x, 72, x + 200, 150, 0xff303a40);
        center(g, font, text(key), x, 82, 200, 1.5f, MUTED);
        center(g, font, Component.literal(value), x, 108, 200, 2.6f, index == 3 ? AMBER : TEAL);
    }

    private static void button(GuiGraphics g, Font font, String key, int x, int width) {
        g.fill(x, 458, x + width, 500, 0xff3f4e57);
        center(g, font, text(key), x, 470, width, 1.7f, TEAL);
    }
}
