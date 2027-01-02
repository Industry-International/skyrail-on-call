package com.xkmxz.skyrail_on_call.server.train.generation;

import com.xkmxz.skyrail_on_call.server.network.SnapshotPolicy;
import com.xkmxz.skyrail_on_call.config.Config;
import com.xkmxz.skyrail_on_call.config.ConfigHistory;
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
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import static java.util.concurrent.CompletableFuture.completedFuture;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public final class GenerationSettings {
    public static CompletableFuture<CustomPacketPayload> handle(Submission request, String locale,
                                                               ConfigHistory.Actor actor, BooleanSupplier allowed) {
        var version = Config.version("generation");
        var current = Config.configuredGeneration();
        var entries = catalog(current, locale);
        if (entries.size() > GenerationPayload.MAX_ROWS || tooLarge(entries)) {
            return completedFuture(new State(request.token(), Result.TOO_LARGE));
        }
        if (!version.equals(Config.version("generation")))
            return completedFuture(new State(request.token(), Result.CONFLICT));
        UUID layout = GenerationPayload.layout(entries);
        UUID revision = revision(version, layout);
        if (request instanceof Request) return completedFuture(new State(request.token(), Result.READY, revision, entries));
        var query = (Conditional) request;
        switch (SnapshotPolicy.catalog(query, layout, revision)) {
            case FULL -> {
                return completedFuture(new State(query.token(), query.saving() ? Result.CONFLICT : Result.READY, revision, entries));
            }
            case UNCHANGED -> {
                return completedFuture(new GenerationPayload.Weights(query.token(), false, revision, new int[0]));
            }
            case WEIGHTS -> {
                int[] values = entries.stream().mapToInt(Entry::weight).toArray();
                return completedFuture(new GenerationPayload.Weights(query.token(), query.saving(), revision, values));
            }
            case APPLY -> { }
        }
        var changes = query.patch().changes();

        // 所有改动先写入副本，任一行无效时整批放弃。
        var packs = new LinkedHashMap<>(current.packs());
        var groups = new LinkedHashMap<>(current.groups());
        var applied = new ArrayList<Change>();
        int previous = -1;
        for (var change : changes) {
            int i = change.index();
            if (i <= previous || i >= entries.size()) return completedFuture(new State(request.token(), Result.FAILED));
            previous = i;
            var entry = entries.get(i);
            int weight = change.weight();
            if (entry.kind() == Kind.MISSING || entry.kind() == Kind.GROUP && weight == 0) {
                return completedFuture(new State(request.token(), Result.FAILED));
            }
            if (weight == entry.weight()) continue;
            if (entry.kind() == Kind.PACK && weight == 0) {
                packs.remove(entry.id());
            } else if (entry.kind() == Kind.PACK && TrainGeneration.validPack(entry.id() + "=" + weight)) {
                packs.put(entry.id(), weight);
            } else if (entry.kind() == Kind.GROUP && TrainGeneration.validGroup(entry.id() + "=" + weight)) {
                groups.put(entry.id(), weight);
            } else {
                return completedFuture(new State(request.token(), Result.FAILED));
            }
            entries.set(i, entry.withWeight(weight));
            applied.add(change);
        }
        var updated = new TrainGeneration(packs, groups);
        var updates = updated.equals(current) ? List.<Config.Change>of() : Config.generationChanges(updated);
        return Config.commit(updates, actor, version, allowed)
            .thenApply(saved -> new Saved(new Patch(request.token(), revision(saved, layout), applied)));
    }

    private static UUID revision(Config.Version settings, UUID layout) {
        return UUID.nameUUIDFromBytes((settings.revision() + "|" + layout).getBytes(StandardCharsets.UTF_8));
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
