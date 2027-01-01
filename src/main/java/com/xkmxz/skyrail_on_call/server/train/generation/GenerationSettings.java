package com.xkmxz.skyrail_on_call.server.train.generation;

import com.xkmxz.skyrail_on_call.config.Config;
import com.xkmxz.skyrail_on_call.config.TrainGeneration;
import com.xkmxz.skyrail_on_call.server.train.network.GenerationPayload;
import com.xkmxz.skyrail_on_call.server.train.network.GenerationPayload.Entry;
import com.xkmxz.skyrail_on_call.server.train.network.GenerationPayload.Kind;
import com.xkmxz.skyrail_on_call.server.train.network.GenerationPayload.Request;
import com.xkmxz.skyrail_on_call.server.train.network.GenerationPayload.Result;
import com.xkmxz.skyrail_on_call.server.train.network.GenerationPayload.State;
import com.xkmxz.skyrail_on_call.train.template.TrainSeries.CarriageRange;
import com.xkmxz.skyrail_on_call.train.template.TrainTemplates;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import net.minecraft.network.chat.Component;

public final class GenerationSettings {
    public static State handle(Request request, String locale) {
        var current = Config.generation();
        var entries = catalog(current, locale);
        if (entries.size() > GenerationPayload.MAX_ROWS || tooLarge(entries)) {
            return new State(request.token(), Result.TOO_LARGE);
        }
        UUID revision = revision(current, entries);
        if (!request.saving()) return new State(request.token(), Result.READY, revision, entries);
        if (!revision.equals(request.revision()) || request.weights().length != entries.size()) {
            return new State(request.token(), Result.CONFLICT);
        }

        // 仅按服务端目录顺序接收权重，缺失依赖和暂时移除的模板保留原配置。
        var packs = new LinkedHashMap<>(current.packs());
        var groups = new LinkedHashMap<>(current.groups());
        for (int i = 0; i < entries.size(); i++) {
            var entry = entries.get(i);
            int weight = request.weights()[i];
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
            entries.set(i, new Entry(entry.kind(), entry.id(), entry.name(), weight, entry.carriages(), entry.dependencies()));
        }
        var updated = new TrainGeneration(packs, groups);
        if (!updated.equals(current)) Config.saveGeneration(updated);
        return new State(request.token(), Result.SAVED, revision(updated, entries), entries);
    }

    private static UUID revision(TrainGeneration settings, List<Entry> entries) {
        var version = new StringBuilder(settings.toString());
        for (var entry : entries) version.append('|').append(entry.kind()).append(':').append(entry.id());
        return UUID.nameUUIDFromBytes(version.toString().getBytes(StandardCharsets.UTF_8));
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
