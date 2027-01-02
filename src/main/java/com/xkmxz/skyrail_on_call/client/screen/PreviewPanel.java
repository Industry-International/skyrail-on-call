package com.xkmxz.skyrail_on_call.client.screen;

import static com.xkmxz.skyrail_on_call.client.screen.ConfigScreen.drawText;
import static com.xkmxz.skyrail_on_call.client.screen.PerformanceScreen.label;

import com.xkmxz.skyrail_on_call.server.train.runtime.PreviewTimings.Report;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

final class PreviewPanel {
    private static final int TEXT = 0xfff4ebdc;
    private static final int TEAL = 0xff63dfc7;
    private static final int AMBER = 0xffffc467;
    private static final int[] X = {34, 286, 482, 672};
    private final Component[][] table = new Component[5][4];
    private final long[] series;
    private final long highest;
    private final Component peak, footer;

    PreviewPanel(Report report) {
        series = report.tickPeaks();
        highest = Arrays.stream(series).max().orElse(0);
        peak = label("preview_peak", time(highest));
        footer = report.requests() == 0 ? label("preview_empty")
            : label("preview_footer", report.requests(), report.busiestTick());
        table[0] = new Component[]{label("preview_metric"), label("preview_sum"),
            label("preview_mean"), label("preview_max")};
        var totals = report.totals();
        var peaks = report.peaks();
        row(1, "preview_time", totals.nanos(), peaks.nanos(), report.requests(), true);
        row(2, "preview_searches", totals.searches(), peaks.searches(), report.requests(), false);
        row(3, "preview_candidates", totals.candidates(), peaks.candidates(), report.requests(), false);
        row(4, "preview_geometry", totals.geometryNanos(), peaks.geometryNanos(), report.requests(), true);
    }

    private static String time(double nanos) {
        if (nanos > 0 && nanos < 10_000) return String.format(Locale.ROOT, "%.1f µs", nanos / 1000);
        return String.format(Locale.ROOT, "%.2f ms", nanos / 1_000_000);
    }

    private void row(int index, String key, long total, long max, long count, boolean duration) {
        var cells = table[index];
        cells[0] = label(key);
        cells[1] = Component.literal(duration ? time(total) : Long.toString(total));
        if (count == 0) {
            cells[2] = cells[3] = Component.literal("—");
            return;
        }
        double mean = (double) total / count;
        cells[2] = Component.literal(duration ? time(mean) : String.format(Locale.ROOT, "%.2f", mean));
        cells[3] = Component.literal(duration ? time(max) : Long.toString(max));
    }

    List<Component> draw(GuiGraphics g, Font font, int mx, int my, boolean timeout) {
        drawText(g, font, label("preview_chart"), 24, 74, 590, TEAL, 1.8f, false);
        drawText(g, font, peak, 628, 74, 212, AMBER, 1.7f, false);
        g.fill(20, 106, 840, 239, 0xff0f151a);
        List<Component> tooltip = List.of();
        for (int i = 0; i < series.length; i++) {
            int x = 40 + 13 * i;
            if (series[i] > 0) {
                int height = Math.max(1, (int) (121.0 * series[i] / highest));
                g.fill(x, 232 - height, x + 10, 232, series[i] == highest ? AMBER : TEAL);
            }
            if (mx >= x && mx < x + 13 && my >= 106 && my < 239) {
                g.renderOutline(x, 106, 13, 133, TEXT);
                tooltip = List.of(label("preview_hover", series.length - i, time(series[i])));
            }
        }
        drawText(g, font, label("preview_start"), 24, 243, 210, TEXT, 1.6f, false);
        drawText(g, font, label("preview_now"), 778, 243, 62, TEXT, 1.6f, false);
        for (int row = 0; row < table.length; row++) {
            int y = 272 + row * 40;
            g.fill(20, y, 840, y + 38, row % 2 == 0 ? 0xff202a30 : 0xff263138);
            for (int col = 0; col < X.length; col++) {
                int right = col + 1 < X.length ? X[col + 1] : 840;
                int color = row == 0 ? TEAL : col == 3 ? AMBER : TEXT;
                drawText(g, font, table[row][col], X[col], y + 10, right - X[col] - 12, color, 1.7f, false);
            }
        }
        drawText(g, font, timeout ? label("timeout") : footer, 24, 484, 812, timeout ? AMBER : TEXT, 1.6f, false);
        return tooltip;
    }
}
