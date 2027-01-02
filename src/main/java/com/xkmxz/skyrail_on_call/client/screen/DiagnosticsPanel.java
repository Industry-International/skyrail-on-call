package com.xkmxz.skyrail_on_call.client.screen;

import static com.xkmxz.skyrail_on_call.client.screen.NetworkPanel.bytes;
import static com.xkmxz.skyrail_on_call.client.screen.PerformanceScreen.label;

import com.xkmxz.skyrail_on_call.server.train.network.DiagnosticsPayload.Report;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

final class DiagnosticsPanel {
    private static final int TEAL = 0xff63dfc7;
    private static final int AMBER = 0xffffc467;
    private static final int MUTED = 0xffabb8bd;
    private static final int TEXT = 0xfff4ebdc;
    private static final int[] X = {32, 305, 451, 558, 712};
    private static final String[] HEADERS = {"channel", "payload", "packets", "second_peak", "largest"};
    private final Component[] cards;
    private final Component summary, events, traffic;
    private final List<List<Component>> rows = new ArrayList<>();
    private final Report report;

    DiagnosticsPanel(Report report) {
        this.report = report;
        var b = report.budget();
        cards = new Component[]{
            label("ratio", b.peakDeliveries(), limit(report.deliveries(), "")),
            label("ratio", bytes(b.peakBytes()), limit(report.kib(), " KiB")),
            label("queue", b.queued(), b.oldest(), report.delay())
        };
        summary = label("throttled", b.limitedTicks(), b.forced());
        events = label("events", b.spawns(), b.edits(), b.owners(), b.removals());
        traffic = label("recipients", report.broadcasts(), report.recipients());
        for (var row : report.rows()) {
            rows.add(List.of(row.channel().displayName(), Component.literal(bytes(row.bytes())),
                Component.literal(Long.toString(row.packets())), Component.literal(bytes(row.peak()) + "/s"),
                Component.literal(bytes(row.largest()))));
        }
    }

    private static Component limit(int value, String unit) {
        return value == 0 ? label("unlimited") : Component.literal(value + unit);
    }

    private static int bar(long value, long max, int width) {
        return max <= 0 ? 0 : (int) (width * Math.min(1.0, (double) value / max));
    }

    private void card(GuiGraphics g, Font font, int index, String title, long value, long max) {
        int x = 20 + index * 276;
        int color = index == 2 || max > 0 && value > max ? AMBER : TEAL;
        g.fill(x, 74, x + 268, 168, 0xff263138);
        ConfigScreen.drawText(g, font, label(title), x + 14, 85, 240, MUTED, 1.7f, false);
        ConfigScreen.drawText(g, font, cards[index], x + 14, 110, 240, color, 2.1f, false);
        g.fill(x + 14, 148, x + 254, 153, 0xff48565c);
        g.fill(x + 14, 148, x + 14 + bar(value, max, 240), 153, color);
    }

    List<Component> draw(GuiGraphics g, Font font, int mx, int my, boolean timeout) {
        var budget = report.budget();
        card(g, font, 0, "delivery_budget", budget.peakDeliveries(), report.deliveries());
        card(g, font, 1, "byte_budget", budget.peakBytes(), report.kib() * 1024L);
        card(g, font, 2, "queue_budget", budget.oldest(), report.delay());
        ConfigScreen.drawText(g, font, timeout ? label("timeout") : summary, 24, 181, 812, AMBER, 1.7f, false);
        ConfigScreen.drawText(g, font, events, 24, 210, 812, TEXT, 1.7f, false);
        ConfigScreen.drawText(g, font, label("hotspots"), 24, 251, 460, TEAL, 1.9f, false);
        if (report.enabled()) ConfigScreen.drawText(g, font, traffic, 500, 252, 336, MUTED, 1.7f, false);
        if (rows.isEmpty()) {
            ConfigScreen.drawText(g, font, label(report.enabled() ? "no_traffic" : "network_disabled"),
                180, 367, 510, MUTED, 1.7f, false);
            return List.of();
        }
        List<Component> tooltip = List.of();
        for (int j = 0; j < X.length; j++)
            ConfigScreen.drawText(g, font, label(HEADERS[j]), X[j], 285, width(j), MUTED, 1.7f, false);
        for (int i = 0; i < rows.size(); i++) {
            int y = 312 + i * 38;
            var row = report.rows().get(i);
            g.fill(20, y, 840, y + 35, i % 2 == 0 ? 0xff263138 : 0xff202a30);
            g.fill(20, y, 20 + bar(row.bytes(), report.rows().getFirst().bytes(), 820), y + 3,
                row.channel().upload ? 0xff9eb6ff : TEAL);
            for (int j = 0; j < X.length; j++)
                ConfigScreen.drawText(g, font, rows.get(i).get(j), X[j], y + 8, width(j), TEXT, 1.6f, false);
            if (mx >= 20 && mx < 840 && my >= y && my < y + 35)
                tooltip = List.of(rows.get(i).getFirst(), label("channel_peak", bytes(row.peak()), bytes(row.largest())));
        }
        return tooltip;
    }

    private static int width(int column) {
        return (column + 1 < X.length ? X[column + 1] : 840) - X[column] - 8;
    }
}
