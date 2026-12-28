package com.xkmxz.skyrail_on_call.train.template;

import com.google.gson.JsonObject;
import java.net.URI;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import net.neoforged.fml.ModList;

public record RequiredMod(String name, String id, URI download) {
    public RequiredMod {
        if (name.isBlank() || name.length() > 128 || name.chars().anyMatch(Character::isISOControl)
            || !id.matches("[a-z][a-z0-9_]{1,63}") || download.getHost() == null
            || download.getUserInfo() != null || download.toString().length() > 512
            || !("https".equalsIgnoreCase(download.getScheme()) || "http".equalsIgnoreCase(download.getScheme()))) {
            throw new IllegalArgumentException("Invalid required mod");
        }
    }

    public boolean installed() {
        return ModList.get().isLoaded(id);
    }

    public JsonObject json() {
        var value = new JsonObject();
        value.addProperty("name", name);
        value.addProperty("mod_id", id);
        value.addProperty("download_url", download.toString());
        return value;
    }

    public static List<RequiredMod> read(JsonObject series) {
        if (!series.has("required_mods")) return List.of();
        var entries = series.getAsJsonArray("required_mods");
        var result = new ArrayList<RequiredMod>();
        var ids = new HashSet<String>();
        for (var entry : entries) {
            var value = entry.getAsJsonObject();
            var mod = new RequiredMod(StylePacks.string(value.get("name")), StylePacks.string(value.get("mod_id")),
                URI.create(StylePacks.string(value.get("download_url"))));
            if (!ids.add(mod.id())) throw new IllegalArgumentException("Duplicate required mod " + mod.id());
            result.add(mod);
        }
        return List.copyOf(result);
    }
}
