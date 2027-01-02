package com.xkmxz.skyrail_on_call.client.screen;

import com.xkmxz.skyrail_on_call.client.network.ClientSession;
import com.xkmxz.skyrail_on_call.server.config.ConfigPayload;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import javax.annotation.Nonnull;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import static com.xkmxz.skyrail_on_call.client.screen.ConfigLabels.label;
import static com.xkmxz.skyrail_on_call.client.screen.ModConfigScreen.configFrame;

final class ConfigHistoryScreen extends ConfigScreen {
    private static final int ROWS = 6;
    private final Screen parent;
    private final ModConfigScreen previous;
    private final ClientSession session;
    private final List<Map.Entry<String, String>> entries = new ArrayList<>();
    private CompletableFuture<ConfigPayload.State> pending;
    private UUID revision;
    private String module = "history";
    private String status = "remote_loading";
    private int offset;
    private boolean saving;
    private boolean reopen;

    ConfigHistoryScreen(ModConfigScreen previous, Screen parent, ClientSession session) {
        super(label("history.title"));
        this.previous = previous;
        this.parent = parent;
        this.session = session;
        read(module);
    }

    private void read(String target) {
        module = target;
        offset = 0;
        entries.clear();
        revision = null;
        status = "remote_loading";
        pending = session.readConfig(module);
    }

    private void button(int x, int y, int width, String key, int color, Runnable action) {
        addRenderableWidget(new ModConfigScreen.ConfigButton(x, y, width, 15, label(key), color, action))
            .active = pending == null;
    }

    @Override
    protected void layoutScreen() {
        clearWidgets();
        boolean history = module.equals("history");
        button(12, 36, 66, "history.title", history ? AMBER : METAL, () -> select("history"));
        button(12, 57, 66, "history.audit", history ? METAL : AMBER, () -> select("audit"));
        button(355, 33, 60, "remote_refresh", METAL, () -> select(module));
        if (history && revision != null) {
            for (int i = offset; i < Math.min(offset + ROWS, entries.size()); i++) {
                var entry = entries.get(i);
                button(353, 76 + 28 * (i - offset), 60, "history.restore", AMBER, () -> confirm(entry));
            }
        }
        if (offset > 0) button(248, 254, 54, "history.prev", METAL, () -> move(-ROWS));
        if (offset + ROWS < entries.size()) button(306, 254, 54, "history.next", METAL, () -> move(ROWS));
        button(367, 254, 55, "back", METAL, this::onClose);
    }

    private void select(String target) {
        read(target);
        layoutScreen();
    }

    private void move(int step) {
        offset += step;
        layoutScreen();
    }

    private void confirm(Map.Entry<String, String> entry) {
        var client = minecraft;
        if (client == null || !session.active()) return;
        client.setScreen(new ConfirmScreen(accepted -> {
            if (!session.active()) return;
            if (accepted) {
                pending = session.saveConfig(module, revision, Map.of("restore", entry.getKey()));
                saving = true;
                status = "remote_saving";
            }
            client.setScreen(this);
        }, label("history.confirm"), label("history.scope", entry.getValue(), entry.getKey())));
    }

    @Override
    public boolean isPauseScreen() {
        return pending == null;
    }

    @Override
    public void tick() {
        if (!session.active()) {
            if (!status.equals("admin.disconnected")) {
                entries.clear();
                pending = null;
                saving = false;
                revision = null;
                status = "admin.disconnected";
                layoutScreen();
            }
            return;
        }
        if (pending == null || !pending.isDone()) return;
        try {
            var reply = pending.join();
            revision = null;
            status = switch (reply.result()) {
                case READY -> {
                    revision = reply.revision();
                    entries.addAll(reply.values().entrySet());
                    if (module.equals("history")) entries.sort(Map.Entry.<String, String>comparingByKey().reversed());
                    else entries.sort(java.util.Comparator.comparingInt(e -> Integer.parseInt(e.getKey())));
                    yield entries.isEmpty() ? "history.empty" : "history.hint";
                }
                case SAVED -> {
                    entries.clear();
                    yield "history.saved";
                }
                case DENIED -> { entries.clear(); yield "history.denied"; }
                case INVALID -> "history.invalid";
                case CONFLICT -> "remote_conflict";
                case BUSY -> "admin.busy";
                case FAILED -> "history.failed";
                case ROLLBACK_FAILED -> "admin.rollback";
            };
        } catch (CompletionException | java.util.concurrent.CancellationException | NumberFormatException failure) {
            entries.clear();
            revision = null;
            status = saving ? "admin.unknown" : "admin.unavailable";
        }
        if (saving) {
            session.setCatalog(null);
            reopen = true;
        }
        pending = null;
        saving = false;
        layoutScreen();
    }

    @Override
    public void onClose() {
        if (!saving && minecraft != null) minecraft.setScreen(reopen ? new ModConfigScreen(parent) : previous);
    }

    @Override
    public void renderBackground(@Nonnull GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        configFrame(g);
        text(g, font, title, 10, 7, 210, INK);
        text(g, font, label("history.source"), 275, 7, 143, INK);
        boolean history = module.equals("history");
        text(g, font, label(history ? "history.title" : "history.audit"), 97, 37, 238, TEXT);
        text(g, font, label(history ? "history.before" : "history.recent"), 97, 54, 317, MUTED);
        for (int i = offset; i < Math.min(offset + ROWS, entries.size()); i++) {
            var entry = entries.get(i);
            int y = 71 + (i - offset) * 28;
            g.fill(96, y, 417, y + 25, CARD);
            String value = entry.getValue();
            int split = Math.min(value.length(), 43);
            text(g, font, Component.literal(history ? value : value.substring(0, split)), 102, y + 3,
                history ? 248 : 308, TEXT);
            text(g, font, Component.literal(history ? entry.getKey() : value.substring(split)), 102, y + 14,
                history ? 248 : 308, MUTED);
        }
        text(g, font, label(status), 10, 257, 233, INK);
    }
}
