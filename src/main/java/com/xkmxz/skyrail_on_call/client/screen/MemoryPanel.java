package com.xkmxz.skyrail_on_call.client.screen;

import static com.xkmxz.skyrail_on_call.client.screen.ConfigScreen.drawText;
import static com.xkmxz.skyrail_on_call.client.screen.PerformanceScreen.label;

import com.mojang.math.Axis;
import com.xkmxz.skyrail_on_call.server.train.network.MemoryPayload;
import com.xkmxz.skyrail_on_call.train.monitor.MemoryHistory;
import com.xkmxz.skyrail_on_call.train.monitor.MemoryHistory.Sample;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.TreeMap;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

final class MemoryPanel {
    private static final String[] MODULES = {"trains", "previews", "history"};
    static final int ROWS = MODULES.length;
    private static final int TEXT = 0xfff4ebdc, MUTED = 0xffabb8bd, TEAL = 0xff63dfc7,
        AMBER = 0xffffc467, BLUE = 0xff9eb6ff, CARD = 0xff263138, GRID = 0xff344047;
    private static final int LEFT = 84, RIGHT = 818, TOP = 200, BOTTOM = 308;
    private static final long GIB = 1L << 30;
    private static final Component DASH = Component.literal("—");
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault());

    private final boolean singleplayer, remoteAvailable;
    private final MemoryHistory localHistory = new MemoryHistory();
    private final TreeMap<Long, Sample> localSamples = new TreeMap<>();
    private final TreeMap<Long, Sample> remoteSamples = new TreeMap<>();
    private boolean local, denied;
    private int selectedRow = -1;

    MemoryPanel(boolean singleplayer, boolean remoteAvailable) {
        this.singleplayer = singleplayer;
        this.remoteAvailable = remoteAvailable;
        local = !remoteAvailable;
    }

    boolean local() {
        return local;
    }

    boolean canSwitch() {
        return remoteAvailable && !singleplayer;
    }

    void switchSource() {
        local = !local;
        selectedRow = -1;
    }

    Component sourceText() {
        return memory(singleplayer ? "integrated" : local ? "client" : "server");
    }

    long cursor() {
        return remoteSamples.isEmpty() ? 0 : remoteSamples.lastKey();
    }

    void accept(MemoryPayload.State packet) {
        denied = !packet.allowed();
        if (packet.base() == 0 || denied) remoteSamples.clear();
        if (denied) return;
        for (var sample : packet.samples()) remoteSamples.put(sample.time(), sample);
        trim(remoteSamples);
    }

    void sampleLocal() {
        if (!localHistory.due()) return;
        var sample = localHistory.record(-1, -1, -1);
        if (!localSamples.isEmpty() && sample.time() <= localSamples.lastKey()) localSamples.clear();
        localSamples.put(sample.time(), sample);
        trim(localSamples);
    }

    private static void trim(TreeMap<Long, Sample> samples) {
        while (samples.size() > MemoryHistory.CAPACITY) samples.pollFirstEntry();
    }

    static int rowTop(int row) {
        return 396 + row * 29;
    }

    static Component rowName(int row) {
        return memory(MODULES[row]);
    }

    void toggleRow(int row) {
        var latest = latest();
        if (latest != null && count(latest, row) >= 0) selectedRow = selectedRow == row ? -1 : row;
    }

    private Sample latest() {
        var samples = local ? localSamples : remoteSamples;
        return samples.isEmpty() ? null : samples.lastEntry().getValue();
    }

    private static int count(Sample sample, int row) {
        return switch (row) {
            case 0 -> sample.trains();
            case 1 -> sample.previews();
            default -> sample.history();
        };
    }

    private static Component memory(String key, Object... args) {
        return label("memory." + key, args);
    }

    private static String gib(long bytes) {
        return String.format(Locale.ROOT, "%.2f GiB", bytes / (double) GIB);
    }

    private static String clock(long time) {
        return CLOCK.format(Instant.ofEpochMilli(time));
    }

    private static void text(GuiGraphics g, Font font, Component value, int x, int y, int width, int color) {
        drawText(g, font, value, x, y, width, color, 1.45f, false);
    }

    private static void right(GuiGraphics g, Font font, Component value, int x, int y, int width, int color) {
        int padding = Math.max(0, width - Math.round(font.width(ConfigScreen.styled(value, false)) * 1.45f));
        text(g, font, value, x + padding, y, width - padding, color);
    }

    static void center(GuiGraphics g, Font font, Component value, int x, int y, int width, float size, int color) {
        int padding = Math.max(0, (width - Math.round(font.width(ConfigScreen.styled(value, false)) * size)) / 2);
        drawText(g, font, value, x + padding, y, width - padding * 2, color, size, false);
    }

    List<Component> draw(GuiGraphics g, Font font, int mx, int my, int minutes, boolean timedOut) {
        var latest = latest();
        var samples = local ? localSamples : remoteSamples;
        long end = latest == null ? 0 : latest.time();
        long start = end - minutes * 60_000L;
        var window = samples.tailMap(start, true).values();
        Sample first = null;
        Sample peak = null;
        long chartMax = 0;
        for (var sample : window) {
            if (first == null) first = sample;
            if (peak == null || sample.used() > peak.used()) peak = sample;
            chartMax = Math.max(chartMax, selectedRow < 0
                ? Math.max(sample.used(), sample.committed()) : count(sample, selectedRow));
        }

        g.fill(0, 0, 860, 520, 0xff181e23);
        g.fill(0, 0, 860, 58, 0xff303a40);
        drawText(g, font, memory("title"), 24, 16, 303, AMBER, 2.3f, true);
        g.fill(360, 10, 574, 48, 0xff3f4e57);
        text(g, font, sourceText(), 372, 21, canSwitch() ? 174 : 194, TEXT);
        if (canSwitch()) text(g, font, Component.literal("▾"), 551, 20, 16, MUTED);
        g.fill(586, 10, 734, 48, 0xff3f4e57);
        text(g, font, label("minutes", minutes), 598, 21, 111, TEXT);
        text(g, font, Component.literal("▾"), 710, 20, 16, MUTED);
        center(g, font, label("back"), 756, 20, 88, 1.7f, TEXT);

        card(g, font, 20, 294, "used_limit", latest == null ? DASH : Component.literal(
            gib(latest.used()) + " / " + (latest.max() > 0 ? gib(latest.max()) : DASH.getString())), TEAL);
        card(g, font, 302, 560, "committed", latest == null ? DASH : Component.literal(gib(latest.committed())), BLUE);
        card(g, font, 568, 832, "peak", peak == null ? DASH : Component.literal(gib(peak.used())), AMBER);
        if (latest != null && latest.max() > 0) {
            double ratio = Math.clamp(latest.used() / (double) latest.max(), 0, 1);
            g.fill(33, 136, 231, 140, 0xff4c5b63);
            g.fill(33, 136, 33 + (int) Math.round(198 * ratio), 140, TEAL);
            right(g, font, Component.literal(Math.round(ratio * 100) + "%"), 235, 130, 45, MUTED);
        }

        g.fill(20, 184, 832, 334, 0xff0f151a);
        Component chartTitle = selectedRow < 0 ? memory("heap") : memory("module_trend", rowName(selectedRow));
        drawText(g, font, chartTitle, 20, 163, 300, TEXT, 1.7f, false);
        if (selectedRow < 0) {
            g.fill(568, 170, 586, 172, TEAL);
            text(g, font, memory("used"), 590, 163, 65, MUTED);
            for (int i = 0; i < 3; i++) g.fill(658 + i * 6, 170, 661 + i * 6, 172, BLUE);
            text(g, font, memory("committed"), 676, 163, 78, MUTED);
            g.fill(758, 168, 764, 174, AMBER);
            text(g, font, memory("peak_legend"), 769, 163, 63, MUTED);
        } else text(g, font, memory(MODULES[selectedRow] + "_tip"), 316, 164, 515, MUTED);

        Sample hovered = null;
        boolean unavailable = local && !remoteAvailable && singleplayer;
        if (latest == null) {
            center(g, font, memory(!local && denied ? "denied" : timedOut ? "stale" : "waiting"),
                20, 246, 812, 1.65f, MUTED);
        } else {
            long step = selectedRow < 0 ? Math.max(1, Math.ceilDiv(chartMax, GIB)) * (GIB / 4)
                : Math.max(1, (chartMax + 3) / 4);
            hovered = chart(g, font, window, peak, start, end, step, mx, my);
        }

        drawText(g, font, memory("modules"), 20, 349, 390, TEAL, 1.7f, false);
        text(g, font, memory("module"), 32, 378, 244, MUTED);
        right(g, font, memory("count"), 280, 378, 116, MUTED);
        right(g, font, memory("change"), 420, 378, 158, MUTED);
        right(g, font, memory("estimate"), 620, 378, 152, MUTED);
        g.fill(20, 394, 832, 396, TEAL);
        int hoverRow = -1;
        for (int i = 0; i < ROWS; i++) {
            int y = rowTop(i);
            int value = latest == null ? -1 : count(latest, i);
            int baseline = first == null ? -1 : count(first, i);
            g.fill(20, y, 832, y + 26, i == selectedRow ? GRID : i % 2 == 0 ? CARD : 0xff222c32);
            text(g, font, rowName(i), 32, y + 7, 248, TEXT);
            right(g, font, value < 0 ? DASH : Component.literal(Integer.toString(value)), 280, y + 7, 116, TEXT);
            int delta = value - baseline;
            right(g, font, value < 0 || baseline < 0 ? DASH : Component.literal((delta > 0 ? "+" : "") + delta),
                420, y + 7, 158, delta == 0 ? TEXT : TEAL);
            right(g, font, DASH, 620, y + 7, 152, MUTED);
            if (value >= 0) text(g, font, Component.literal(i == selectedRow ? "⌄" : "›"), 805, y + 6, 18, MUTED);
            if (mx >= 20 && mx < 832 && my >= y && my < y + 26) hoverRow = i;
        }
        g.fill(20, 490, 832, 491, GRID);
        boolean stale = timedOut;
        text(g, font, memory(unavailable ? "unsupported" : local ? "local_scope" : "scope"), 20, 499, 570, MUTED);
        if (latest != null)
            right(g, font, memory(stale ? "last_stale" : "last", clock(end)), 595, 499, 237, stale ? AMBER : MUTED);
        if (hovered != null) {
            var time = Component.literal(clock(hovered.time()));
            if (selectedRow >= 0) return List.of(time, memory("module_value", rowName(selectedRow), count(hovered, selectedRow)));
            return List.of(time, memory("module_value", memory("used"), gib(hovered.used())),
                memory("module_value", memory("committed"), gib(hovered.committed())));
        }
        if (hoverRow >= 0) return List.of(memory(MODULES[hoverRow] + "_tip"));
        return List.of();
    }

    private static void card(GuiGraphics g, Font font, int left, int right, String key, Component value, int color) {
        g.fill(left, 70, right, 152, CARD);
        text(g, font, memory(key), left + 13, 82, right - left - 26, MUTED);
        drawText(g, font, value, left + 13, 104, right - left - 26, color, 2.15f, false);
    }

    private Sample chart(GuiGraphics g, Font font, Iterable<Sample> window, Sample peak,
                         long start, long end, long step, int mx, int my) {
        for (int i = 0; i <= 4; i++) {
            int y = BOTTOM - (BOTTOM - TOP) * i / 4;
            g.fill(LEFT, y, RIGHT, y + 1, GRID);
            String tick = selectedRow < 0 ? String.format(Locale.ROOT, "%.2f", step * i / (double) GIB)
                : Long.toString(step * i);
            right(g, font, Component.literal(tick), 28, y - 6, 42, MUTED);
        }
        if (selectedRow < 0) text(g, font, Component.literal("GiB"), 155, 164, 46, MUTED);
        for (int i = 0; i <= 4; i++) {
            var time = Component.literal(clock(start + (end - start) * i / 4));
            int x = LEFT + (RIGHT - LEFT) * i / 4;
            if (i == 0) text(g, font, time, x, 317, 80, MUTED);
            else if (i == 4) right(g, font, time, x - 80, 317, 80, MUTED);
            else center(g, font, time, x - 40, 317, 80, 1.35f, MUTED);
        }
        Sample previous = null;
        Sample hovered = null;
        int previousX = 0, previousY = 0, previousCommitted = 0;
        int nearest = 11;
        for (var sample : window) {
            int x = x(sample, start, end);
            int y = y(selectedRow < 0 ? sample.used() : count(sample, selectedRow), step);
            int committed = y(sample.committed(), step);
            if (previous != null && sample.time() - previous.time() <= 2_000L * MemoryHistory.INTERVAL_SECONDS) {
                if (selectedRow < 0) {
                    for (int dash = previousX; dash < x; dash++) {
                        if ((dash - LEFT) % 7 < 4) g.fill(dash, previousCommitted, dash + 1, previousCommitted + 1, BLUE);
                    }
                    if (previousCommitted != committed)
                        g.fill(x, Math.min(previousCommitted, committed), x + 1, Math.max(previousCommitted, committed) + 1, BLUE);
                }
                line(g, previousX, previousY, x, y);
            } else g.fill(x - 1, y - 1, x + 2, y + 2, TEAL);
            if (sample.time() == end) g.fill(x - 2, y - 2, x + 3, y + 3, TEAL);
            int distance = Math.abs(x - mx);
            if (my >= TOP && my <= BOTTOM && distance <= nearest) {
                nearest = distance;
                hovered = sample;
            }
            previous = sample;
            previousX = x;
            previousY = y;
            previousCommitted = committed;
        }
        if (selectedRow < 0 && peak != null) {
            int x = x(peak, start, end), y = y(peak.used(), step);
            g.fill(x - 3, y - 3, x + 4, y + 4, AMBER);
        }
        return hovered;
    }

    private static int x(Sample sample, long start, long end) {
        return LEFT + (int) Math.round((RIGHT - LEFT) * (sample.time() - start) / (double) (end - start));
    }

    private static int y(long value, long step) {
        return BOTTOM - (int) Math.round((BOTTOM - TOP) * Math.clamp(value / (4.0 * step), 0, 1));
    }

    private static void line(GuiGraphics g, int x1, int y1, int x2, int y2) {
        if (x1 == x2 && y1 == y2) return;
        g.pose().pushPose();
        g.pose().translate(x1, y1, 0);
        g.pose().mulPose(Axis.ZP.rotation((float) Math.atan2(y2 - y1, x2 - x1)));
        g.fill(0, -1, (int) Math.ceil(Math.hypot(x2 - x1, y2 - y1)), 1, TEAL);
        g.pose().popPose();
    }
}
