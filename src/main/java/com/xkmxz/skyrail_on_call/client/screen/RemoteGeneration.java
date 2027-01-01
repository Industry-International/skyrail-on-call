package com.xkmxz.skyrail_on_call.client.screen;

import static com.xkmxz.skyrail_on_call.client.screen.ConfigLabels.label;

import com.xkmxz.skyrail_on_call.config.TrainGeneration;
import com.xkmxz.skyrail_on_call.server.train.network.GenerationPayload.Change;
import com.xkmxz.skyrail_on_call.server.train.network.GenerationPayload.Entry;
import com.xkmxz.skyrail_on_call.server.train.network.GenerationPayload.Kind;
import com.xkmxz.skyrail_on_call.server.train.network.GenerationPayload.Patch;
import com.xkmxz.skyrail_on_call.server.train.network.GenerationPayload.Request;
import com.xkmxz.skyrail_on_call.server.train.network.GenerationPayload.Result;
import com.xkmxz.skyrail_on_call.server.train.network.GenerationPayload.Saved;
import com.xkmxz.skyrail_on_call.server.train.network.GenerationPayload.State;
import com.xkmxz.skyrail_on_call.server.train.network.GenerationPayload.Submission;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;

final class RemoteGeneration {
    private static long sequence;
    private long pending;
    private long deadline;
    private State snapshot;
    private boolean conflict;
    private String status = "remote_loading";
    private final Map<String, Entry> packs = new LinkedHashMap<>();
    private final Map<String, Entry> groups = new LinkedHashMap<>();
    private final Map<String, Component> choices = new LinkedHashMap<>();
    private final Set<String> missing = new LinkedHashSet<>();

    void refresh() {
        send(Request.load(++sequence));
    }

    void apply(TrainGeneration draft) {
        if (!canApply()) return;
        var connection = Minecraft.getInstance().getConnection();
        if (connection != null && connection.hasChannel(Patch.TYPE) && connection.hasChannel(Saved.TYPE)) {
            var changes = new ArrayList<Change>();
            for (int i = 0; i < snapshot.entries().size(); i++) {
                var entry = snapshot.entries().get(i);
                int weight = weight(draft, entry);
                if (weight != entry.weight()) changes.add(new Change(i, weight));
            }
            send(new Patch(++sequence, snapshot.revision(), changes));
        } else {
            int[] weights = snapshot.entries().stream().mapToInt(entry -> weight(draft, entry)).toArray();
            send(new Request(++sequence, snapshot.revision(), weights));
        }
    }

    private static int weight(TrainGeneration draft, Entry entry) {
        return switch (entry.kind()) {
            case PACK -> draft.packs().getOrDefault(entry.id(), 0);
            case GROUP -> draft.groups().getOrDefault(entry.id(), 0);
            case MISSING -> entry.weight();
        };
    }

    private void send(Submission request) {
        pending = request.token();
        deadline = Util.getMillis() + 15000;
        status = request instanceof Request full && !full.saving() ? "remote_loading" : "remote_saving";
        PacketDistributor.sendToServer(request);
    }

    boolean receiveSaved(Patch patch) {
        if (pending == 0 || pending != patch.token() || snapshot == null) return false;
        var entries = new ArrayList<>(snapshot.entries());
        for (var change : patch.changes()) {
            if (change.index() >= entries.size()) {
                refresh();
                return true;
            }
            entries.set(change.index(), entries.get(change.index()).withWeight(change.weight()));
        }
        for (var change : patch.changes()) {
            var entry = entries.get(change.index());
            (entry.kind() == Kind.PACK ? packs : groups).put(entry.id(), entry);
        }
        snapshot = new State(patch.token(), Result.SAVED, patch.revision(), entries);
        pending = 0;
        status = "remote_saved";
        return true;
    }

    boolean receive(State state, Map<String, Integer> packWeights, Map<String, Integer> groupWeights) {
        if (pending == 0 || pending != state.token()) return false;
        pending = 0;
        status = switch (state.result()) {
            case READY -> "remote_hint";
            case SAVED -> "remote_saved";
            case DENIED -> "remote_denied";
            case CONFLICT -> "remote_conflict";
            case TOO_LARGE -> "remote_large";
            default -> "remote_failed";
        };
        boolean refreshed = state.refreshedAfterConflict();
        if (state.result() == Result.CONFLICT && !refreshed) conflict = true;
        if (state.result() == Result.DENIED) snapshot = null;
        if (!refreshed && state.result() != Result.READY && state.result() != Result.SAVED) return true;
        if (refreshed) status = "remote_reloaded";

        snapshot = state;
        conflict = false;
        packs.clear();
        groups.clear();
        choices.clear();
        missing.clear();
        packWeights.clear();
        groupWeights.clear();
        for (var entry : state.entries()) {
            if (entry.kind() == Kind.PACK) {
                packs.put(entry.id(), entry);
                if (entry.weight() > 0) packWeights.put(entry.id(), entry.weight());
            } else {
                groups.put(entry.id(), entry);
                if (entry.kind() == Kind.MISSING) missing.add(entry.id());
                else choices.put(entry.id(), Component.literal(entry.name()));
                if (entry.weight() != 0) groupWeights.put(entry.id(), entry.weight());
            }
        }
        return true;
    }

    void edited() {
        status = "remote_hint";
    }

    boolean timedOut() {
        if (!busy() || Util.getMillis() < deadline) return false;
        pending = 0;
        status = "remote_timeout";
        return true;
    }

    boolean busy() { return pending != 0; }
    boolean ready() { return snapshot != null && !busy(); }
    boolean canApply() { return ready() && !conflict; }
    Component status() { return label(conflict && !busy() && snapshot != null ? "remote_conflict" : status); }
    Map<String, Component> choices() { return choices; }
    Set<String> missing() { return missing; }
    Entry group(String id) { return groups.get(id); }

    Component packLabel(String id) {
        return id.isEmpty() ? label("single_blueprints") : Component.literal(packs.get(id).name());
    }
}
