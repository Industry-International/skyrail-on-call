package com.xkmxz.skyrail_on_call.client.screen;

import com.xkmxz.skyrail_on_call.client.network.ClientNetwork;
import com.xkmxz.skyrail_on_call.client.network.ClientSession;
import static com.xkmxz.skyrail_on_call.server.train.runtime.PerformanceHistory.TOTAL;

import com.xkmxz.skyrail_on_call.server.train.network.MonitorPayload.Request;
import com.xkmxz.skyrail_on_call.server.train.network.MonitorPayload.Resume;
import com.xkmxz.skyrail_on_call.server.train.network.MonitorPayload.State;
import com.xkmxz.skyrail_on_call.server.train.network.MemoryPayload;
import com.xkmxz.skyrail_on_call.server.train.network.CachePayload;
import com.xkmxz.skyrail_on_call.server.train.network.DiagnosticsPayload;
import com.xkmxz.skyrail_on_call.server.train.network.PreviewPayload;
import com.xkmxz.skyrail_on_call.server.train.network.TrafficPayload;
import com.xkmxz.skyrail_on_call.server.train.runtime.NetworkTraffic.Snapshot;
import com.xkmxz.skyrail_on_call.server.train.runtime.PerformanceHistory.Sample;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainTimings.Stage;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import javax.annotation.Nonnull;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class PerformanceScreen extends ConfigScreen {
    private static final int UP = 0xff9eb6ff;
    private static final int DOWN = 0xff70d4ff;
    private static final int TEAL = 0xff63dfc7;
    private static final int AMBER = 0xffffc467;
    private static final int TEXT = 0xfff4ebdc;
    private static final int MUTED = 0xffabb8bd;
    private static final int CHART_DESIGN_WIDTH = 720;
    private static final int[] MINUTES = {1, 5, 15, 60, 180};
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault());
    private static final Stage[] STAGES = Stage.values();
    private final ClientSession session = ClientSession.current();
    private final Screen parent;
    private final TreeMap<Long, Sample> samples = new TreeMap<>();
    private MonitorCache cache;
    private CompletableFuture<State> loading;
    private State cached;
    private State live;
    private long pending;
    private long nextRequest;
    private int selected = TOTAL;
    private int range = 1;
    private boolean timedOut;
    private String networkMessage;
    private boolean network;
    private boolean preview;
    private boolean memory;
    private CachePanel caches;
    private MemoryPanel memoryPanel;
    private PreviewPanel previewPanel;
    private boolean diagnostics;
    private boolean details;
    private NetworkDetailsPanel detailsPanel;
    private DiagnosticsPanel diagnosticsPanel;
    private long trafficCursor;
    private Snapshot trafficSnapshot;
    private NetworkPanel panel;
    private List<Component> networkTooltip = List.of();
    private Sample[] columns;
    private Sample[] uploads;
    private Sample[] downloads;
    private float trafficMax;
    private float chartMax;
    private int barWidth;

    public static Component titleText() {
        return label("title");
    }

    static Component label(String key, Object... args) {
        return Component.translatable("skyrail_on_call.monitor." + key, args);
    }

    public PerformanceScreen(Screen parent) {
        super(titleText());
        this.parent = parent;
    }

    private boolean awaiting(long token) {
        return session != null && session.active() && token != 0 && token == pending;
    }

    public static void receive(State packet, boolean resumed) {
        var client = Minecraft.getInstance();
        if (packet.token() == 0) {
            client.setScreen(new PerformanceScreen(null));
        } else if (client.screen instanceof PerformanceScreen screen && !screen.network && !screen.preview
            && !screen.memory && screen.caches == null && screen.awaiting(packet.token())) {
            screen.accept(packet, resumed);
        }
    }

    public static void receiveCache(CachePayload.State packet) {
        if (!(Minecraft.getInstance().screen instanceof PerformanceScreen screen)
            || screen.caches == null || !screen.awaiting(packet.token())) return;
        screen.pending = 0;
        screen.timedOut = false;
        screen.caches.state = packet;
        screen.nextRequest = packet.allowed() ? Util.getMillis() + 5000 : Long.MAX_VALUE;
    }

    private void toggleCaches() {
        caches = caches == null ? new CachePanel() : null;
        resetView();
    }

    public static void receiveMemory(MemoryPayload.State packet) {
        if (!(Minecraft.getInstance().screen instanceof PerformanceScreen screen) || !screen.memory
            || screen.memoryPanel.local() || !screen.awaiting(packet.token())) return;
        screen.pending = 0;
        screen.timedOut = false;
        screen.memoryPanel.accept(packet);
        screen.nextRequest = packet.allowed() ? Util.getMillis() + 5000 : Long.MAX_VALUE;
    }

    public static void receivePreview(PreviewPayload.State packet) {
        if (!(Minecraft.getInstance().screen instanceof PerformanceScreen screen)
            || !screen.preview || !screen.awaiting(packet.token())) return;
        screen.pending = 0;
        screen.timedOut = false;
        screen.previewPanel = packet.report() == null ? null : new PreviewPanel(packet.report());
        screen.networkMessage = packet.allowed() ? "preview_disabled" : "denied";
        screen.nextRequest = packet.allowed() ? Util.getMillis() + 1000 : Long.MAX_VALUE;
    }

    public static void receiveDiagnostics(DiagnosticsPayload.State packet) {
        if (!(Minecraft.getInstance().screen instanceof PerformanceScreen screen)
            || !screen.diagnostics || !screen.awaiting(packet.token())) return;
        screen.pending = 0;
        screen.timedOut = false;
        var report = packet.report();
        screen.diagnosticsPanel = report == null ? null : new DiagnosticsPanel(report);
        screen.detailsPanel = packet.details() == null ? null : new NetworkDetailsPanel(packet.details());
        if (screen.details && packet.details() == null) screen.networkMessage = "details_disabled";
        if (!packet.allowed()) {
            screen.networkMessage = "denied";
            screen.trafficSnapshot = null;
            screen.trafficCursor = 0;
        }
        screen.nextRequest = !packet.allowed() ? Long.MAX_VALUE : Util.getMillis() + 1000;
    }

    public static void receiveUpdate(TrafficPayload.Update packet) {
        if (!(Minecraft.getInstance().screen instanceof PerformanceScreen screen) || !screen.network || screen.diagnostics
            || !screen.awaiting(packet.token())) return;
        if (packet.base() != 0 && (packet.base() != screen.trafficCursor || screen.trafficSnapshot == null)) {
            screen.trafficCursor = 0;
            screen.pending = 0;
            screen.nextRequest = 0;
            return;
        }
        screen.acceptTraffic(new TrafficPayload.State(packet.token(), true, packet.merge(screen.trafficSnapshot)), packet.cursor());
    }

    public static void receiveTraffic(TrafficPayload.State packet) {
        var client = Minecraft.getInstance();
        if (client.screen instanceof PerformanceScreen screen && screen.network && !screen.diagnostics
            && screen.awaiting(packet.token())) {
            screen.acceptTraffic(packet, 0);
        }
    }

    private void acceptTraffic(TrafficPayload.State packet, long cursor) {
        pending = 0;
        timedOut = false;
        trafficCursor = cursor;
        trafficSnapshot = packet.snapshot();
        panel = trafficSnapshot == null ? null : new NetworkPanel(trafficSnapshot, Minecraft.getInstance().hasSingleplayerServer());
        networkMessage = packet.allowed() ? "network_disabled" : "denied";
        nextRequest = packet.allowed() ? Util.getMillis() + 1000 : Long.MAX_VALUE;
    }

    private void togglePreview() {
        preview = !preview;
        resetView();
    }

    private void toggleMemory() {
        memory = !memory;
        if (memoryPanel == null) {
            var connection = Minecraft.getInstance().getConnection();
            boolean remoteAvailable = connection != null && connection.hasChannel(MemoryPayload.Request.TYPE)
                && connection.hasChannel(MemoryPayload.State.TYPE);
            memoryPanel = new MemoryPanel(Minecraft.getInstance().hasSingleplayerServer(), remoteAvailable);
        }
        resetView();
    }

    private void nextRange() {
        range = (range + 1) % MINUTES.length;
        rebuildWidgets();
    }

    private void toggleNetwork() {
        network = !network;
        diagnostics = false;
        details = false;
        resetView();
    }

    private void toggleDiagnostics() {
        if (details) details = false;
        else diagnostics = !diagnostics;
        resetView();
    }

    private void resetView() {
        previewPanel = null;
        diagnosticsPanel = null;
        detailsPanel = null;
        panel = null;
        networkMessage = preview ? "preview_wait" : "network_wait";
        pending = 0;
        timedOut = false;
        nextRequest = 0;
        rebuildWidgets();
    }

    private static boolean compatible(State previous, State packet) {
        return previous != null && packet.world().equals(previous.world()) && packet.mask() == previous.mask()
            && packet.seconds() == previous.seconds() && packet.now() >= previous.now();
    }

    private void accept(State packet, boolean resumed) {
        pending = 0;
        timedOut = false;
        boolean changed = !compatible(live, packet);
        boolean wasOverview = overview();
        boolean hadHistory = cached != null || !samples.isEmpty();
        if (changed) {
            samples.clear();
            selected = TOTAL;
        }
        if (resumed && compatible(cached, packet)) {
            for (Sample sample : cached.samples()) samples.put(sample.time(), sample);
        }
        cached = null;
        live = packet;
        for (Sample sample : packet.samples()) samples.put(sample.time(), sample);
        while (samples.size() > 3600) samples.pollFirstEntry();
        if (!packet.samples().isEmpty()) {
            cache.save(packet, List.copyOf(samples.values()));
        } else if (packet.seconds() >= 0 && hadHistory && samples.isEmpty()) {
            cache.discard();
        }
        nextRequest = Util.getMillis() + Math.clamp(packet.seconds(), 1, 5) * 1000L;
        columns = null;
        if (changed || wasOverview != overview()) rebuildWidgets();
    }

    @Override
    public void tick() {
        if (minecraft == null || minecraft.screen != this || minecraft.player == null || session == null || !session.active()) return;
        if (memory && memoryPanel.local()) {
            memoryPanel.sampleLocal();
            return;
        }
        long now = Util.getMillis();
        if (now < nextRequest) return;
        if (caches != null && (!caches.available || caches.local())) return;
        if (!network && !preview && !memory && caches == null) {
            if (live != null && live.seconds() < 0) return;
            if (loading != null) {
                if (!loading.isDone()) return;
                cached = loading.getNow(null);
                loading = null;
            }
        }
        if (session.throttleMonitor()) return;
        timedOut = pending != 0;
        pending = session.nextToken();
        nextRequest = now + 6000;
        if (caches != null) {
            ClientNetwork.send(new CachePayload.Request(pending));
        } else if (memory) {
            ClientNetwork.send(new MemoryPayload.Request(pending, memoryPanel.cursor()));
        } else if (preview) {
            ClientNetwork.send(new PreviewPayload.Request(pending));
        } else if (diagnostics) {
            ClientNetwork.send(new DiagnosticsPayload.Request(pending, details));
        } else if (network) {
            ClientNetwork.send(new TrafficPayload.Poll(pending, trafficCursor));
        } else if (cached != null) {
            ClientNetwork.send(new Resume(pending, cached.world(), cached.now(), cached.seconds(),
                cached.mask(), cached.samples().getLast().time()));
        } else {
            ClientNetwork.send(new Request(pending, samples.isEmpty() ? 0 : samples.lastKey()));
        }
    }

    // OpenPencil 的 860 × 520 画板以 2:1 放入配置界面的设计坐标系。
    private static final int X = (FRAME_WIDTH - 430) / 2;
    private static final int Y = (FRAME_HEIGHT - 260) / 2;
    private Sample hovered;

    private boolean combined() {
        return overview() && samples.lastEntry().getValue().hasTraffic();
    }

    private boolean overview() {
        return selected == TOTAL && !samples.isEmpty();
    }

    @Override
    protected void layoutScreen() {
        if (cache == null) {
            cache = ClientCaches.current().monitor();
            loading = cache.load();
        }
        columns = null;
        if (caches != null) {
            for (int i = 0; i < CachePanel.TABS.size(); i++) {
                int tab = i;
                control(172 + i * 116, 10, 110, 38, CachePanel.text(CachePanel.TABS.get(i)), () -> {
                    caches.tab = tab;
                    resetView();
                });
            }
            control(756, 8, 88, 40, label("back"), this::onClose);
            if (caches.local()) {
                control(20, 458, 200, 42, CachePanel.text("clearMap"), () -> clearLocal("map"));
                control(230, 458, 220, 42, CachePanel.text("clearMonitor"), () -> clearLocal("monitor"));
            } else {
                control(560, 458, 110, 42, CachePanel.text("refresh"), () -> nextRequest = 0);
            }
            control(680, 458, 160, 42, CachePanel.text("manage"),
                () -> Minecraft.getInstance().setScreen(ModConfigScreen.cacheSettings(this)));
            return;
        }
        if (memory) {
            if (memoryPanel.canSwitch()) control(360, 10, 214, 38, memoryPanel.sourceText(), () -> {
                memoryPanel.switchSource();
                resetView();
            });
            control(586, 10, 148, 38, label("minutes", MINUTES[range]), this::nextRange);
            control(756, 8, 88, 40, label("back"), this::onClose);
            for (int i = 0; i < MemoryPanel.ROWS; i++) {
                int row = i;
                control(20, MemoryPanel.rowTop(row), 812, 26, MemoryPanel.rowName(row), () -> memoryPanel.toggleRow(row));
            }
            return;
        }
        if (preview) {
            control(570, 8, 170, 40, label("overview"), this::togglePreview);
            control(756, 8, 88, 40, label("back"), this::onClose);
            return;
        }
        if (selected == TOTAL) {
            if (network) control(426, 8, 138, 40, label("overview"), this::toggleNetwork);
            else {
                control(220, 10, 100, 38, label("preview"), this::togglePreview);
                control(326, 10, 100, 38, label("network"), this::toggleNetwork);
                control(432, 10, 100, 38, label("memory.title"), this::toggleMemory);
                control(538, 10, 100, 38, CachePanel.text("title"), this::toggleCaches);
            }
        }
        if (network) {
            if (diagnostics && !details) {
                control(286, 8, 134, 40, label("details"), () -> {
                    details = true;
                    resetView();
                });
            }
            control(570, 8, 170, 40, label(diagnostics && !details ? "network" : "diagnostics"), this::toggleDiagnostics);
            control(756, 8, 88, 40, label("back"), this::onClose);
            return;
        }
        boolean home = overview();
        control(756, home ? 8 : 12, 88, 40, label("back"), this::onClose);
        control(home ? 644 : 608, home ? 10 : 82, home ? 100 : 228, 38,
            label(home ? "minutes" : "range", MINUTES[range]), this::nextRange);
        if (home) {
            for (int i = 0; i < TOTAL; i++) {
                if ((live.mask() & (1 << i)) == 0) continue;
                int stage = i;
                control(20 + i % 3 * 276, 282 + i / 3 * 48, 268, 42, module(i), () -> select(stage));
            }
        } else if (selected != TOTAL) {
            control(24, 82, 246, 38, module(selected), () -> {
                int next = selected;
                do {
                    next = (next + 1) % TOTAL;
                } while ((live.mask() & (1 << next)) == 0);
                select(next);
            });
        }
    }

    private void clearLocal(String name) {
        var client = Minecraft.getInstance();
        client.setScreen(new net.minecraft.client.gui.screens.ConfirmScreen(accepted -> {
            if (accepted && session != null && session.active()) {
                ClientCaches.current().clear(name);
                if (name.equals("monitor")) {
                    cached = null;
                    loading = null;
                }
            }
            client.setScreen(this);
        }, CachePanel.text("confirm"), CachePanel.text(name)));
    }

    private void select(int stage) {
        selected = stage;
        rebuildWidgets();
    }

    private void control(int x, int y, int w, int h, Component name, Runnable action) {
        addRenderableWidget(new ModConfigScreen.ConfigButton(X + x / 2, Y + y / 2, w / 2, h / 2, name, CARD, action, false) {
            @Override
            protected void renderWidget(@Nonnull GuiGraphics g, int mouseX, int mouseY, float partialTick) {
                if (isHoveredOrFocused())
                    g.renderOutline(getX(), getY(), getWidth(), getHeight(), AMBER);
            }
        });
    }

    private Component module(int stage) {
        return label(STAGES[stage].name().toLowerCase(Locale.ROOT));
    }

    @Override
    public void onClose() {
        if (caches != null) toggleCaches();
        else if (memory) toggleMemory();
        else if (preview) togglePreview();
        else if (diagnostics) toggleDiagnostics();
        else if (network) toggleNetwork();
        else if (selected != TOTAL) select(TOTAL);
        else if (minecraft != null) minecraft.setScreen(parent);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    private static String number(float value) {
        return String.format(Locale.ROOT, value >= 1000 ? "%.0f" : "%.1f", value);
    }

    private static String clock(long time) {
        return CLOCK.format(Instant.ofEpochMilli(time));
    }

    private void caption(GuiGraphics g, Component value, int x, int y, int width, int color) {
        drawText(g, font, value, x, y, width, color, 1.7f, false);
    }

    @Override
    public void render(@Nonnull GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        hovered = null;
        networkTooltip = List.of();
        super.render(g, mouseX, mouseY, partialTick);
        if (!networkTooltip.isEmpty()) g.renderComponentTooltip(font, networkTooltip, mouseX, mouseY);
        if (hovered != null) {
            var lines = new java.util.ArrayList<Component>();
            lines.add(Component.literal(clock(hovered.time())));
            lines.add(label("mean", number(hovered.means()[selected])));
            lines.add(label("peak", number(hovered.peaks()[selected])));
            if (hovered.hasTraffic()) {
                lines.add(NetworkPanel.rate("up", Math.round((double) hovered.up())));
                lines.add(NetworkPanel.rate("down", Math.round((double) hovered.down())));
            }
            lines.add(label("trains", hovered.trains()));
            lines.add(label("temporary", hovered.temporary()));
            g.renderComponentTooltip(font, lines, mouseX, mouseY);
        }
    }

    @Override
    public void renderBackground(@Nonnull GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        g.pose().pushPose();
        g.pose().translate(X, Y, 0);
        g.pose().scale(0.5f, 0.5f, 1);
        if (caches != null) {
            caches.draw(g, font, timedOut || session == null || !session.active());
            g.pose().popPose();
            return;
        }
        if (memory) {
            networkTooltip = memoryPanel.draw(g, font, (mouseX - X) * 2, (mouseY - Y) * 2,
                MINUTES[range], timedOut || session == null || !session.active());
            g.pose().popPose();
            return;
        }
        boolean home = preview || network || overview();
        g.fill(0, 0, 860, 520, 0xff181e23);
        g.fill(0, 0, 860, home ? 58 : 64, 0xff303a40);
        if (preview) {
            drawText(g, font, label("preview_title"), 24, 16, 530, AMBER, 2.3f, true);
            caption(g, label("overview"), 590, 20, 142, TEAL);
            caption(g, label("back"), 780, 20, 64, TEXT);
            if (previewPanel == null) caption(g, label(timedOut ? "timeout" : networkMessage), 164, 248, 620, MUTED);
            else networkTooltip = previewPanel.draw(g, font, (mouseX - X) * 2, (mouseY - Y) * 2, timedOut);
            g.pose().popPose();
            return;
        }
        String heading = details ? "details_title" : diagnostics ? "diagnostics" : "network";
        drawText(g, font, network ? label(heading) : title, 24, home ? 16 : 19,
            !network && selected == TOTAL ? 184 : diagnostics && !details ? 242 : 392, AMBER, 2.3f, true);
        if (selected == TOTAL) {
            if (network) caption(g, label("overview"), 440, 20, 120, TEAL);
            else {
                var links = List.of(label("preview"), label("network"), label("memory.title"), CachePanel.text("title"));
                for (int i = 0; i < links.size(); i++) {
                    int x = 220 + 106 * i;
                    g.fill(x, 10, x + 100, 48, 0xff3f4e57);
                    g.fill(x, 46, x + 100, 48, TEAL);
                    MemoryPanel.center(g, font, links.get(i), x, 20, 100, 1.7f, TEAL);
                }
            }
        }
        caption(g, label("back"), 780, home ? 20 : 23, 64, TEXT);
        if (network) {
            if (diagnostics && !details) caption(g, label("details"), 298, 20, 116, TEAL);
            caption(g, label(diagnostics && !details ? "network" : "diagnostics"), 590, 20, 142, TEAL);
            if (details && detailsPanel != null)
                detailsPanel.draw(g, font, timedOut);
            else if (diagnostics && diagnosticsPanel != null)
                networkTooltip = diagnosticsPanel.draw(g, font, (mouseX - X) * 2, (mouseY - Y) * 2, timedOut);
            else if (panel == null) caption(g, label(timedOut ? "timeout" : networkMessage), 250, 248, 540, MUTED);
            else networkTooltip = panel.draw(g, font, (mouseX - X) * 2, (mouseY - Y) * 2, timedOut);
            g.pose().popPose();
            return;
        }
        if (home) {
            MemoryPanel.center(g, font, label("minutes", MINUTES[range]), 644, 20, 100, 1.7f, TEXT);
            dashboard(g);
        } else {
            g.fill(24, 82, 270, 120, 0xff43515a);
            g.fill(608, 82, 836, 120, 0xff43515a);
            caption(g, selected == TOTAL ? label("choose") : label("module", module(selected)), 40, 92, 220, TEXT);
            caption(g, label("range", MINUTES[range]), 624, 92, 208, TEXT);
            g.fill(24, 182, 836, 446, 0xff0f151a);
            if (samples.isEmpty()) waiting(g);
            else detail(g);
        }
        if (!samples.isEmpty()) chart(g, (mouseX - X) * 2, (mouseY - Y) * 2);
        g.pose().popPose();
    }

    private void waiting(GuiGraphics g) {
        String key = "waiting";
        if (timedOut) key = "timeout";
        else if (live != null && live.seconds() < 0) key = "denied";
        else if (live != null && live.mask() == 0) key = "disabled";
        else if (live != null) key = "sampling";
        Component message = label(key);
        int x = Math.max(32, 430 - Math.round(font.width(styled(message, false)) * 0.85f));
        caption(g, message, x, 306, 828 - x, MUTED);
    }

    private void dashboard(GuiGraphics g) {
        Sample latest = samples.lastEntry().getValue();
        for (int i = 0; i < 4; i++) {
            int x = 20 + i * 206;
            g.fill(x, 70, x + 200, 114, 0xff303a40);
        }
        caption(g, label("total", number(latest.means()[TOTAL])), 28, 84, 186, TEAL);
        caption(g, label("maximum", number(latest.peaks()[TOTAL])), 234, 84, 186, AMBER);
        if (combined()) {
            caption(g, NetworkPanel.rate("up", Math.round((double) latest.up())), 440, 84, 186, UP);
            caption(g, NetworkPanel.rate("down", Math.round((double) latest.down())), 646, 84, 186, DOWN);
            caption(g, label("trains", latest.trains()), 440, 486, 186, TEXT);
            caption(g, label("temporary", latest.temporary()), 646, 486, 186, TEXT);
        } else {
            caption(g, label("trains", latest.trains()), 440, 84, 186, TEXT);
            caption(g, label("temporary", latest.temporary()), 646, 84, 186, TEXT);
        }
        g.fill(20, 126, 840, 270, 0xff0f151a);
        float max = 0;
        for (int i = 0; i < TOTAL; i++) max = Math.max(max, latest.means()[i]);
        for (int i = 0; i < TOTAL; i++) {
            if ((live.mask() & (1 << i)) == 0) continue;
            int x = 20 + i % 3 * 276;
            int y = 282 + i / 3 * 48;
            g.fill(x, y, x + 268, y + 42, 0xff303a40);
            caption(g, module(i), x + 10, y + 11, 145, TEXT);
            caption(g, label("value", number(latest.means()[i])), x + 159, y + 11, 104, TEAL);
            if (max > 0) g.fill(x, y + 39, x + Math.round(268 * latest.means()[i] / max), y + 42, TEAL);
        }
        caption(g, timedOut ? label("timeout") : label("interval", live.seconds()), 20, 486, combined() ? 405 : 820, MUTED);
    }

    private void detail(GuiGraphics g) {
        Sample latest = samples.lastEntry().getValue();
        caption(g, label("mean", number(latest.means()[selected])), 26, 142, 232, TEAL);
        caption(g, label("peak", number(latest.peaks()[selected])), 266, 142, 400, AMBER);
        caption(g, Component.literal(clock(latest.time())), 742, 142, 100, MUTED);
        var footer = label("detail", live.seconds(), latest.trains(), latest.temporary());
        caption(g, timedOut ? label("timeout") : footer, 26, 486, 810, MUTED);
    }

    // 只在数据、窗口或选择变化后重算。多条记录落在同一像素时保留峰值最高的一条。
    private void prepareChart(int pixels, long start, long span) {
        columns = new Sample[pixels];
        boolean joint = combined();
        uploads = joint ? new Sample[pixels] : null;
        downloads = joint ? new Sample[pixels] : null;
        trafficMax = 1;
        chartMax = 1;
        double spacing = (double) pixels * live.seconds() * 1000 / span;
        int maxWidth = Math.max(1, pixels / 30);
        barWidth = Math.clamp((int) Math.round(spacing * 2 / 3), 1, maxWidth);
        if (joint) barWidth = Math.max(2, barWidth);
        int stride = joint ? 2 : 1;
        for (Sample sample : samples.subMap(start, true, live.now(), true).values()) {
            int column = (int) ((sample.time() - start) * (pixels - barWidth) / span);
            column -= column % stride;
            float peak = sample.peaks()[selected];
            if (columns[column] == null || peak >= columns[column].peaks()[selected]) columns[column] = sample;
            chartMax = Math.max(chartMax, peak);
            // 压缩时间轴时分别保留三个峰值，悬停读取命中柱对应的原始窗口。
            if (joint && sample.hasTraffic()) {
                if (uploads[column] == null || sample.up() >= uploads[column].up()) uploads[column] = sample;
                if (downloads[column] == null || sample.down() >= downloads[column].down()) downloads[column] = sample;
                trafficMax = Math.max(trafficMax, Math.max(sample.up(), sample.down()));
            }
        }
    }

    private void chart(GuiGraphics g, int mouseX, int mouseY) {
        boolean home = overview();
        int x = home ? 76 : 86;
        int y = home ? 138 : 206;
        boolean joint = combined();
        int bottom = joint ? 184 : home ? 246 : 418;
        int h = bottom - y;
        int ticks = home ? 1 : 4;
        long span = MINUTES[range] * 60_000L;
        long start = live.now() - span;
        // 当前矩阵已包含整页自适应缩放和画板缩放，再换算到窗口物理像素。
        double scale = g.pose().last().pose().m00() * Minecraft.getInstance().getWindow().getGuiScale();
        int pixels = Math.max(2, (int) Math.round(CHART_DESIGN_WIDTH * scale));
        int rows = Math.max(1, (int) Math.round(h * scale));
        if (columns == null || columns.length != pixels) prepareChart(pixels, start, span);
        if (joint) {
            g.fill(x, 188, x + CHART_DESIGN_WIDTH, 189, 0xff344047);
            drawText(g, font, Component.literal("µs"), 30, 154, 42, MUTED, 1.3f, false);
            drawText(g, font, Component.literal(NetworkPanel.bytes(Math.round((double) trafficMax)) + "/s"),
                23, 198, 50, MUTED, 1.3f, false);
        }
        for (int i = 0; i <= ticks; i++) {
            int row = y + h * i / ticks;
            if (!home) g.fill(82, row, 812, row + 1, 0xff344047);
            var value = Component.literal(number(chartMax * (ticks - i) / ticks));
            drawText(g, font, value, home ? 30 : 38, row - 7, 42, MUTED, 1.4f, false);
        }
        drawText(g, font, Component.literal(clock(start)), home ? 74 : 28, home ? 250 : 454, 94, MUTED, 1.4f, false);
        drawText(g, font, Component.literal(clock(live.now())), home ? 735 : 756, home ? 250 : 454, 90, MUTED, 1.4f, false);
        double mouseColumn = (mouseX - x) * (double) pixels / CHART_DESIGN_WIDTH;
        double nearest = Math.max(5 * scale, barWidth / 2.0);
        g.pose().pushPose();
        g.pose().translate(x, bottom, 0);
        g.pose().scale((float) CHART_DESIGN_WIDTH / pixels, (float) h / rows, 1);
        for (int i = 0; i < columns.length; i++) {
            Sample sample = columns[i];
            if (sample == null) continue;
            int peak = Math.round(rows * sample.peaks()[selected] / chartMax);
            int mean = Math.round(rows * sample.means()[selected] / chartMax);
            g.fill(i, -peak, i + barWidth, 0, AMBER);
            g.fill(i, -mean, i + barWidth, 0, TEAL);
            double distance = Math.abs(i + barWidth / 2.0 - mouseColumn);
            if (distance <= nearest && mouseY >= y && mouseY <= bottom) {
                nearest = distance;
                hovered = sample;
            }
        }
        g.pose().popPose();
        if (joint) drawTraffic(g, x, pixels, mouseColumn, mouseY, scale);
        if (samples.lastKey() < start) caption(g, label("empty"), 330, y + h / 2, 440, MUTED);
    }

    private void drawTraffic(GuiGraphics g, int x, int pixels, double mouseColumn, int mouseY, double scale) {
        int height = Math.max(1, (int) Math.round(52 * scale));
        double nearest = Math.max(5 * scale, barWidth / 2.0);
        int half = Math.max(1, barWidth / 2);
        g.pose().pushPose();
        g.pose().translate(x, 246, 0);
        g.pose().scale((float) CHART_DESIGN_WIDTH / pixels, 52f / height, 1);
        for (int i = 0; i < downloads.length; i++) {
            if (downloads[i] == null) continue;
            float down = downloads[i].down();
            float up = uploads[i].up();
            if (down > 0) g.fill(i, -Math.max(1, Math.round(height * down / trafficMax)), i + half, 0, DOWN);
            if (up > 0) g.fill(i + half, -Math.max(1, Math.round(height * up / trafficMax)), i + barWidth, 0, UP);
            double distance = Math.abs(i + barWidth / 2.0 - mouseColumn);
            if (mouseY >= 194 && mouseY <= 246 && distance <= nearest) {
                nearest = distance;
                hovered = mouseColumn < i + half ? downloads[i] : uploads[i];
            }
        }
        g.pose().popPose();
    }
}
