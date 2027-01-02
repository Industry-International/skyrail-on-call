package com.xkmxz.skyrail_on_call.client.screen;

import com.xkmxz.skyrail_on_call.client.network.ClientSession;
import com.xkmxz.skyrail_on_call.config.Config;
import com.xkmxz.skyrail_on_call.server.config.ConfigPayload;
import com.xkmxz.skyrail_on_call.server.config.ConfigPayload.State;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeoutException;
import net.minecraft.network.chat.Component;
import net.minecraft.client.gui.screens.ConfirmScreen;

import static com.xkmxz.skyrail_on_call.client.screen.ConfigLabels.label;

/** 只在当前界面的客户端线程消费回执。切页时等旧读取结束，但丢弃它的内容。 */
final class RemoteSettings {
    private record Snapshot(UUID revision, Map<String, String> values) {}

    private final ClientSession session = ClientSession.current();
    private final ModConfigScreen screen;
    private final Map<String, Snapshot> snapshots = new HashMap<>();
    private final ArrayDeque<String> reads = new ArrayDeque<>();
    private CompletableFuture<State> pending;
    private boolean discard;
    private boolean saving;
    private boolean locked;
    private boolean disconnected;
    private int retryTicks;
    private int retries;
    private Component status = Component.empty();

    RemoteSettings(ModConfigScreen screen) {
        this.screen = screen;
    }

    void open(String... modules) {
        snapshots.clear();
        reads.clear();
        discard = pending != null;
        locked = false;
        retries = retryTicks = 0;
        Collections.addAll(reads, modules);
        status = reads.isEmpty() ? Component.empty() : label("remote_loading");
        requestNext();
    }

    private void requestNext() {
        if (pending != null || reads.isEmpty() || retryTicks > 0) return;
        if (session == null || !session.active()) {
            fail("admin.disconnected", true);
            return;
        }
        pending = session.readConfig(reads.getFirst());
    }

    boolean ready() {
        return !snapshots.isEmpty() && reads.isEmpty() && session != null && session.active();
    }

    boolean saving() {
        return saving;
    }

    boolean locked() {
        return saving || locked;
    }

    Component status() {
        return status;
    }

    void save(String module, Map<String, String> draft) {
        var connection = session;
        if (connection == null || !ready() || locked()) return;
        var baseline = snapshots.get(module);
        if (baseline == null || !baseline.values.keySet().containsAll(draft.keySet())
            || draft.values().stream().anyMatch(value -> value.length() > 128)) {
            screen.message(label("invalid_values"));
            return;
        }
        var changes = new HashMap<>(draft);
        changes.entrySet().removeAll(baseline.values.entrySet());
        if (changes.isEmpty()) {
            screen.message(label("admin.unchanged"));
            return;
        }
        if (module.equals("safety") || module.equals("signals") || module.equals("compatibility")) {
            var detail = Component.empty().append(label("admin.risk"));
            changes.forEach((key, value) -> {
                String before = baseline.values.get(key);
                if (module.equals("compatibility")) {
                    detail.append("\n").append(label("block_disassembly")).append("  ")
                        .append(label(Boolean.parseBoolean(before) ? "toggle_off" : "toggle_on"))
                        .append(" → ").append(label(Boolean.parseBoolean(value) ? "toggle_off" : "toggle_on"));
                } else {
                    var title = module.equals("signals") ? Component.translatable("skyrail_on_call.configuration." + key)
                        : label(key);
                    detail.append("\n").append(title).append("  " + before + " → " + value);
                }
            });
            //noinspection resource
            var client = screen.game();
            client.setScreen(new ConfirmScreen(confirmed -> {
                if (!connection.active()) return;
                client.setScreen(screen);
                if (confirmed && snapshots.get(module) == baseline) submit(connection, module, baseline, changes);
            }, label("admin.confirm", label("admin." + module)), detail));
            return;
        }
        submit(connection, module, baseline, changes);
    }

    private void submit(ClientSession connection, String module, Snapshot baseline, Map<String, String> changes) {
        pending = connection.saveConfig(module, baseline.revision, changes);
        saving = true;
        status = label("remote_saving");
        screen.message(Component.empty());
    }

    void tick() {
        if (session == null || !session.active()) {
            if (!disconnected) {
                disconnected = true;
                pending = null;
                saving = false;
                fail("admin.disconnected", true);
                screen.message(Component.empty());
            }
            return;
        }
        if (retryTicks > 0 && --retryTicks == 0) requestNext();
        if (pending == null || !pending.isDone()) return;
        var reply = pending;
        pending = null;
        if (discard) {
            discard = false;
            requestNext();
            return;
        }
        try {
            receive(reply.join());
        } catch (CompletionException | java.util.concurrent.CancellationException error) {
            fail(error.getCause() instanceof TimeoutException ? "remote_timeout" :
                saving ? "admin.unknown" : "admin.unavailable", !saving);
        }
        saving = false;
        requestNext();
        screen.message(Component.empty());
    }

    private void fail(String key, boolean clear) {
        status = label(key);
        locked = true;
        reads.clear();
        if (clear) snapshots.clear();
    }

    private void receive(State state) {
        String module = state.module();
        switch (state.result()) {
            case READY -> {
                if (saving || !module.equals(reads.peek()) || state.revision().equals(ConfigPayload.EMPTY)
                    || !complete(module, state.values()) || screen.loadSettingsFailed(module, state.values())) {
                    fail("admin.unavailable", true);
                    return;
                }
                snapshots.put(module, new Snapshot(state.revision(), state.values()));
                reads.remove();
                retries = 0;
                if (reads.isEmpty()) status = label("admin.hint");
            }
            case SAVED -> {
                var baseline = snapshots.get(module);
                if (!saving || baseline == null || !baseline.values.keySet().containsAll(state.values().keySet())
                    || state.revision().equals(ConfigPayload.EMPTY)) {
                    fail("admin.unknown", true);
                    return;
                }
                var values = new HashMap<>(baseline.values);
                values.putAll(state.values());
                if (screen.loadSettingsFailed(module, values)) {
                    fail("admin.unknown", true);
                    return;
                }
                snapshots.put(module, new Snapshot(state.revision(), values));
                status = label("admin.saved", label("admin." + module));
            }
            case CONFLICT -> fail("remote_conflict", false);
            case DENIED -> fail("admin.denied", true);
            case ROLLBACK_FAILED -> fail("admin.rollback", true);
            case INVALID -> statusOrFail("invalid_values");
            case FAILED -> statusOrFail(saving ? "admin.failed" : "remote_failed");
            case BUSY -> {
                if (!saving && retries++ == 0) retryTicks = 22;
                else statusOrFail("admin.busy");
            }
        }
    }

    private void statusOrFail(String key) {
        if (saving) status = label(key);
        else fail(key, true);
    }

    private static boolean complete(String module, Map<String, String> values) {
        for (var field : Config.remoteFields()) {
            if (Config.remoteModule(field).equals(module)
                && !values.containsKey(String.join(".", field.getPath()))) return false;
        }
        return true;
    }
}
