package com.xkmxz.skyrail_on_call.client.screen;

import static com.xkmxz.skyrail_on_call.client.screen.PerformanceScreen.label;

import com.xkmxz.skyrail_on_call.server.network.NetworkDiagnostics.Details;
import com.xkmxz.skyrail_on_call.server.network.NetworkDiagnostics.Metric;
import java.util.Locale;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

final class NetworkDetailsPanel {
    private static final int TEAL = 0xff63dfc7;
    private static final int AMBER = 0xffffc467;
    private static final int TEXT = 0xfff4ebdc;
    private static final String[] TITLES = {"wait_ticks", "estimate_error", "patch_rate"};
    private static final Metric[][] ROWS = {
        {Metric.DELIVERIES, Metric.BYTES, Metric.BOTH, Metric.PRIORITY, Metric.OVERSIZE,
            Metric.DEADLINE, Metric.LOW, Metric.CONNECTION, Metric.GLOBAL},
        {Metric.INITIAL, Metric.MISSING, Metric.VERSION, Metric.REFERENCE, Metric.SAVINGS,
            Metric.CURSOR, Metric.WORLD, Metric.CONFIG, Metric.RESYNC}
    };
    private final Component[] cards;
    private final Details data;

    NetworkDetailsPanel(Details data) {
        this.data = data;
        long sent = data.get(Metric.SENT);
        long patches = data.get(Metric.PATCH);
        cards = new Component[] {
            sent == 0 ? Component.literal("—") : Component.literal(String.format(Locale.ROOT, "%.1f / %d",
                (double) data.get(Metric.WAIT) / sent, data.get(Metric.LONGEST))),
            percent(data.get(Metric.ERROR) / 100.0, data.get(Metric.SAMPLES)),
            percent(100.0 * patches, patches + data.get(Metric.NAV_FULL))
        };
    }

    private static Component percent(double sum, long count) {
        return Component.literal(count == 0 ? "—" : String.format(Locale.ROOT, "%.1f%%", sum / count));
    }

    void draw(GuiGraphics g, Font font, boolean timeout) {
        for (int i = 0; i < cards.length; i++) {
            int x = 20 + i * 276;
            g.fill(x, 74, x + 268, 157, 0xff263138);
            ConfigScreen.drawText(g, font, label(TITLES[i]), x + 14, 86, 240, TEXT, 1.7f, false);
            ConfigScreen.drawText(g, font, cards[i], x + 14, 116, 240, i == 1 ? AMBER : TEAL, 2.2f, false);
        }
        for (int column = 0; column < ROWS.length; column++) {
            int x = 20 + column * 414;
            String heading = column == 0 ? "budget_reasons" : "snapshot_reasons";
            ConfigScreen.drawText(g, font, label(timeout && column == 0 ? "timeout" : heading),
                x + 10, 173, 390, timeout ? AMBER : TEAL, 1.8f, false);
            for (int row = 0; row < ROWS[column].length; row++) {
                int y = 202 + row * 34;
                var metric = ROWS[column][row];
                g.fill(x, y, x + 406, y + 32, row % 2 == 0 ? 0xff263138 : 0xff202a30);
                ConfigScreen.drawText(g, font, label("reason." + metric.name().toLowerCase(Locale.ROOT)),
                    x + 10, y + 7, 284, TEXT, 1.7f, false);
                ConfigScreen.drawText(g, font, Component.literal(Long.toString(data.get(metric))),
                    x + 300, y + 7, 100, column == 0 ? AMBER : TEAL, 1.7f, false);
            }
        }
    }
}
