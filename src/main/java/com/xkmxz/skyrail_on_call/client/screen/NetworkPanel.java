package com.xkmxz.skyrail_on_call.client.screen;

import static com.xkmxz.skyrail_on_call.client.screen.PerformanceScreen.label;

import com.xkmxz.skyrail_on_call.server.train.runtime.NetworkTraffic.Channel;
import com.xkmxz.skyrail_on_call.server.train.runtime.NetworkTraffic.Group;
import com.xkmxz.skyrail_on_call.server.train.runtime.NetworkTraffic.Snapshot;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

/** 每次收到快照时汇总表格，渲染时只读取这一份数据。 */
final class NetworkPanel {
    private static final int TEAL = 0xff63dfc7;
    private static final int AMBER = 0xffffc467;
    private static final int TEXT = 0xfff4ebdc;
    private static final int MUTED = 0xffabb8bd;
    private static final int[] LEFT = {30, 245, 405, 580, 700, 840};
    private static final int[] COLORS = {TEXT, TEAL, AMBER, TEXT, TEXT};
    private final Snapshot data;
    private final Component[] cards;
    private final List<Component[]> rows = new ArrayList<>();
    private final List<List<Component>> details = new ArrayList<>();
    private final long peak;
    private final Component footer;
    private final List<Component> summary;

    NetworkPanel(Snapshot data, boolean local) {
        this.data = data;
        rows.add(new Component[]{label("net_module"), label("up"), label("down"), label("packets"), label("largest")});
        int max = 0;
        boolean includesCreate = data.packets().length > Channel.CREATE_ADD.ordinal();
        for (Group group : Group.values()) {
            if (group == Group.CREATE && !includesCreate) continue;
            long up = 0;
            long down = 0;
            long packets = 0;
            int largest = 0;
            var name = label("group." + group.name().toLowerCase(Locale.ROOT));
            var lines = new ArrayList<Component>();
            lines.add(name);
            for (Channel channel : Channel.values()) {
                int i = channel.ordinal();
                if (channel.group != group || data.packets()[i] == 0) continue;
                if (channel.upload) up += data.bytes()[i];
                else down += data.bytes()[i];
                largest = Math.max(largest, data.largest()[i]);
                packets += data.packets()[i];
                lines.add(Component.literal((channel.upload ? "↑ " : "↓ ") + channel.name()
                    + "  " + data.packets()[i] + " ×  ·  " + bytes(data.bytes()[i])));
                lines.add(label("channel_peak", bytes(data.peaks()[i]), bytes(data.largest()[i])));
            }
            max = Math.max(max, largest);
            details.add(lines);
            rows.add(new Component[]{name, Component.literal(bytes(up)), Component.literal(bytes(down)),
                Component.literal(Long.toString(packets)), Component.literal(bytes(largest))});
        }
        long highest = 0;
        for (int i = 0; i < data.up().length; i++) highest = Math.max(highest, data.up()[i] + data.down()[i]);
        peak = highest;
        int last = data.up().length - 1;
        cards = new Component[]{rate("up", data.up()[last]), rate("down", data.down()[last]),
            rate("net_peak", peak), label("max_packet", bytes(max))};
        summary = List.of(summary("up", data.up()), summary("down", data.down()));
        String footerKey = includesCreate ? "broadcast_measured" : "broadcast";
        footer = label(local ? "broadcast_local" : footerKey, data.broadcasts(), data.recipients());
    }

    private static Component summary(String key, long[] series) {
        long[] sorted = series.clone();
        java.util.Arrays.sort(sorted);
        long average = Math.round(java.util.Arrays.stream(series).average().orElse(0));
        int p95 = (int) Math.ceil(sorted.length * 0.95) - 1;
        return label("net_summary", label(key), bytes(average), bytes(sorted[p95]), bytes(sorted[sorted.length - 1]));
    }

    private static Component rate(String key, long value) {
        return Component.empty().append(label(key)).append("  " + bytes(value) + "/s");
    }

    private static String bytes(long n) {
        if (n < 1024) return n + " B";
        if (n < 1024 * 1024) return String.format(Locale.ROOT, "%.1f KiB", n / 1024.0);
        return String.format(Locale.ROOT, "%.1f MiB", n / 1048576.0);
    }

    List<Component> draw(GuiGraphics g, Font font, int mx, int my, boolean timeout) {
        List<Component> tooltip = mx >= 20 && mx < 840 && my >= 70 && my < 114 ? summary : List.of();
        for (int i = 0; i < cards.length; i++) {
            int x = 20 + i * 206;
            g.fill(x, 70, x + 200, 114, 0xff303a40);
            ConfigScreen.drawText(g, font, cards[i], x + 10, 84, 182, COLORS[i + 1], 1.7f, false);
        }
        g.fill(20, 126, 840, 270, 0xff0f151a);
        ConfigScreen.drawText(g, font, Component.literal(bytes(peak)), 24, 136, 50, MUTED, 1.4f, false);
        ConfigScreen.drawText(g, font, Component.literal("−60 s"), 76, 250, 80, MUTED, 1.4f, false);
        ConfigScreen.drawText(g, font, Component.literal("0 s"), 766, 250, 50, MUTED, 1.4f, false);
        for (int i = 0; i < data.up().length; i++) {
            int x = 76 + i * 12;
            long total = data.up()[i] + data.down()[i];
            int h = height(total);
            int up = height(data.up()[i]);
            if (mx >= x && mx < x + 12 && my >= 132 && my < 248) {
                g.fill(x, 132, x + 10, 246, 0xff344047);
                tooltip = List.of(label("ago", data.up().length - i), rate("up", data.up()[i]), rate("down", data.down()[i]));
            }
            g.fill(x, 246 - h, x + 9, 246 - up, AMBER);
            g.fill(x, 246 - up, x + 9, 246, TEAL);
        }
        int rowHeight = Math.min(27, 208 / rows.size());
        for (int i = 0; i < rows.size(); i++) {
            int y = 278 + rowHeight * i;
            boolean hover = i > 0 && mx >= 20 && mx < 840 && my >= y && my < y + rowHeight;
            if (hover) tooltip = details.get(i - 1);
            if (hover || i % 2 == 1) g.fill(20, y, 840, y + rowHeight - 1, hover ? 0xff43515a : 0xff303a40);
            Component[] row = rows.get(i);
            for (int j = 0; j < row.length; j++) {
                ConfigScreen.drawText(g, font, row[j], LEFT[j], y + 4, LEFT[j + 1] - LEFT[j] - 10,
                    i == 0 ? MUTED : COLORS[j], 1.7f, false);
            }
        }
        ConfigScreen.drawText(g, font, timeout ? label("timeout") : footer, 20, 486, 820, MUTED, 1.7f, false);
        return tooltip;
    }

    private int height(long value) {
        return value <= 0 ? 0 : Math.max(1, Math.round(108f * value / Math.max(1, peak)));
    }
}
