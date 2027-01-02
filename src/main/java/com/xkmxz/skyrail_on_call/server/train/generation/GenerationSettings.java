package com.xkmxz.skyrail_on_call.server.train.generation;

import com.xkmxz.skyrail_on_call.server.network.SnapshotPolicy;
import com.xkmxz.skyrail_on_call.config.Config;
import com.xkmxz.skyrail_on_call.config.TrainGeneration;
import com.xkmxz.skyrail_on_call.server.train.network.GenerationPayload;
import com.xkmxz.skyrail_on_call.server.train.network.GenerationPayload.Change;
import com.xkmxz.skyrail_on_call.server.train.network.GenerationPayload.Conditional;
import com.xkmxz.skyrail_on_call.server.train.network.GenerationPayload.Entry;
import com.xkmxz.skyrail_on_call.server.train.network.GenerationPayload.Kind;
import com.xkmxz.skyrail_on_call.server.train.network.GenerationPayload.Patch;
import com.xkmxz.skyrail_on_call.server.train.network.GenerationPayload.Request;
import com.xkmxz.skyrail_on_call.server.train.network.GenerationPayload.Result;
import com.xkmxz.skyrail_on_call.server.train.network.GenerationPayload.Saved;
import com.xkmxz.skyrail_on_call.server.train.network.GenerationPayload.State;
import com.xkmxz.skyrail_on_call.server.train.network.GenerationPayload.Submission;
import com.xkmxz.skyrail_on_call.train.template.TrainSeries.CarriageRange;
import com.xkmxz.skyrail_on_call.train.template.TrainTemplates;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public final class GenerationSettings {
    public static CustomPacketPayload handle(Submission request, String locale) {
        var current = Config.generation();
        var entries = catalog(current, locale);
        if (entries.size() > GenerationPayload.MAX_ROWS || tooLarge(entries)) {
            return new State(request.token(), Result.TOO_LARGE);
        }
        UUID layout = GenerationPayload.layout(entries);
        UUID revision = revision(current, layout);
        if (request instanceof Conditional query) {
            switch (SnapshotPolicy.catalog(query, layout, revision)) {
                case FULL -> {
                    return new State(query.token(), query.saving() ? Result.CONFLICT : Result.READY, revision, entries);
                }
                case UNCHANGED -> {
                    return new GenerationPayload.Weights(query.token(), false, revision, new int[0]);
                }
                case WEIGHTS -> {
                    int[] values = entries.stream().mapToInt(Entry::weight).toArray();
                    return new GenerationPayload.Weights(query.token(), query.saving(), revision, values);
                }
                case APPLY -> request = query.patch();
            }
        }
        if (request instanceof Request full && full.loading()) {
            return new State(request.token(), Result.READY, revision, entries);
        }
        if (!revision.equals(request.revision())) {
            return request instanceof Patch ? new State(request.token(), Result.CONFLICT, revision, entries)
                : new State(request.token(), Result.CONFLICT);
        }

        List<Change> changes;
        if (request instanceof Request full) {
            if (full.weights().length != entries.size()) return new State(request.token(), Result.CONFLICT);
            changes = new ArrayList<>();
            for (int i = 0; i < entries.size(); i++) {
                if (full.weights()[i] != entries.get(i).weight()) changes.add(new Change(i, full.weights()[i]));
            }
        } else {
            changes = ((Patch) request).changes();
        }

        // 所有改动先写入副本，任一行无效时整批放弃。
        var packs = new LinkedHashMap<>(current.packs());
        var groups = new LinkedHashMap<>(current.groups());
        var applied = new ArrayList<Change>();
        int previous = -1;
        for (var change : changes) {
            int i = change.index();
            if (i <= previous || i >= entries.size()) return new State(request.token(), Result.FAILED);
            previous = i;
            var entry = entries.get(i);
            int weight = change.weight();
            if (entry.kind() == Kind.MISSING || entry.kind() == Kind.GROUP && weight == 0) {
                return new State(request.token(), Result.FAILED);
            }
            if (weight == entry.weight()) continue;
            if (entry.kind() == Kind.PACK && weight == 0) {
                packs.remove(entry.id());
            } else if (entry.kind() == Kind.PACK && TrainGeneration.validPack(entry.id() + "=" + weight)) {
                packs.put(entry.id(), weight);
            } else if (entry.kind() == Kind.GROUP && TrainGeneration.validGroup(entry.id() + "=" + weight)) {
                groups.put(entry.id(), weight);
            } else {
                return new State(request.token(), Result.FAILED);
            }
            entries.set(i, entry.withWeight(weight));
            applied.add(change);
        }
        var updated = new TrainGeneration(packs, groups);
        UUID next = revision(updated, layout);
        if (!updated.equals(current)) Config.saveGeneration(updated);
        if (request instanceof Patch) return new Saved(new Patch(request.token(), next, applied));
        return new State(request.token(), Result.SAVED, next, entries);
    }

    private static UUID revision(TrainGeneration settings, UUID layout) {
        // 保存只更新权重，沿用本次请求已经计算出的目录版本。
        return UUID.nameUUIDFromBytes((settings.toString() + "|" + layout).getBytes(StandardCharsets.UTF_8));
    }

    private static boolean tooLarge(List<Entry> entries) {
        int bytes = 32;
        for (var entry : entries) {
            bytes += 24 + entry.id().length() + entry.carriages().length()
                + entry.name().getBytes(StandardCharsets.UTF_8).length
                + entry.dependencies().getBytes(StandardCharsets.UTF_8).length;
            if (bytes > 1_000_000) return true;
        }
        return false;
    }

    private static List<Entry> catalog(TrainGeneration settings, String locale) {
        var entries = new ArrayList<Entry>();
        var seen = new HashSet<String>();
        var missing = TrainTemplates.unavailableSeries();
        var choices = new LinkedHashMap<>(TrainTemplates.choices());
        for (String id : missing) choices.putIfAbsent(id, Component.literal(id));
        choices.forEach((id, label) -> {
            String pack = TrainGeneration.packOf(id);
            String name = pack.isEmpty() ? label.getString(256) : "";
            String count = "1";
            if (!pack.isEmpty()) {
                if (seen.add(pack)) {
                    String title = translated(locale, "pack." + pack + ".name", pack);
                    entries.add(new Entry(Kind.PACK, pack, title, settings.packs().getOrDefault(pack, 0), "", ""));
                }
                name = translated(locale, "series." + id.replace(':', '.'), id.substring(pack.length() + 1));
                var series = TrainTemplates.series(id);
                if (series != null) {
                    int min = series.formation().stream().mapToInt(CarriageRange::min).sum();
                    int max = series.formation().stream().mapToInt(CarriageRange::max).sum();
                    count = min == max ? Integer.toString(min) : min + "–" + max;
                }
            }
            var details = new ArrayList<String>();
            for (var mod : TrainTemplates.requiredMods(id)) {
                details.add((mod.installed() ? "✓ " : "× ") + mod.name() + " (" + mod.id() + ")");
            }
            for (var block : TrainTemplates.missingSeriesBlocks().getOrDefault(id, List.of())) {
                details.add("× " + block);
            }
            entries.add(new Entry(missing.contains(id) ? Kind.MISSING : Kind.GROUP, id, name,
                settings.groups().getOrDefault(id, 0), count, Component.literal(String.join("\n", details)).getString(2048)));
        });
        return entries;
    }

    private static String translated(String locale, String suffix, String fallback) {
        String key = "skyrail_on_call.style_pack." + suffix;
        String value = TrainTemplates.styleTranslation(locale, key);
        if (value == null) value = TrainTemplates.styleTranslation("en_us", key);
        return value == null ? fallback : Component.literal(value.replace("%%", "%")).getString(256);
    }

    private GenerationSettings() {}
}
