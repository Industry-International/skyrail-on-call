package com.xkmxz.skyrail_on_call.train.template;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.xkmxz.skyrail_on_call.train.state.ClaimCost;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import javax.annotation.Nullable;

public final class BlueprintClaimCosts {
    @Nullable
    public static synchronized ClaimCost find(String id) {
        if (!TrainTemplates.validId(id)) return null;
        try {
            return StylePacks.claimCost(read(file()).get(id), id);
        } catch (IOException | RuntimeException invalid) {
            return null;
        }
    }

    public static void save(String id, boolean custom, String item, String count) throws IOException {
        write(id, cost(id, custom, item, count));
    }

    @Nullable
    public static JsonObject cost(String id, boolean custom, String item, String count) {
        if (!TrainTemplates.validId(id)) throw new IllegalArgumentException("Invalid template ID");
        JsonObject cost = null;
        if (custom) {
            cost = new JsonObject();
            cost.addProperty("item", item.trim());
            try {
                cost.addProperty("count", Integer.parseInt(count.trim()));
            } catch (NumberFormatException invalid) {
                cost.addProperty("count", count);
            }
            StylePacks.claimCost(cost, id);
        }
        return cost;
    }

    public static synchronized void saveBlueprint(Path source, String id, net.minecraft.core.Direction front,
                                                  boolean replace, boolean custom, String item, String count) throws IOException {
        JsonObject next = cost(id, custom, item, count);
        Path target = TrainTemplates.importedDirectory().resolve(id + ".nbt");
        Path backup = null;
        if (replace) {
            TrainTemplates.readFile(target);
            backup = Files.createTempFile(target.getParent(), "blueprint-backup-", ".tmp");
        }
        try {
            if (backup != null) Files.copy(target, backup, StandardCopyOption.REPLACE_EXISTING);
            TrainTemplates.writeBlueprint(source, id, front, replace, true);
            try {
                write(id, next);
            } catch (IOException | RuntimeException failure) {
                try {
                    if (backup == null) Files.deleteIfExists(target);
                    else Files.move(backup, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                } catch (IOException rollback) {
                    failure.addSuppressed(rollback);
                    backup = null;
                }
                throw failure;
            }
        } finally {
            if (backup != null) Files.deleteIfExists(backup);
        }
    }

    private static synchronized void write(String id, @Nullable JsonObject cost) throws IOException {
        Path target = file();
        JsonObject entries = read(target);
        if (cost == null) {
            if (entries.remove(id) == null) return;
        } else entries.add(id, cost);

        Files.createDirectories(target.getParent());
        Path staging = Files.createTempFile(target.getParent(), "blueprint-claim-costs-", ".tmp");
        try {
            var gson = new GsonBuilder().setPrettyPrinting().create();
            Files.writeString(staging, gson.toJson(entries) + System.lineSeparator());
            Files.move(staging, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(staging);
        }
    }

    private static JsonObject read(Path path) throws IOException {
        try (var reader = Files.newBufferedReader(path)) {
            return JsonParser.parseReader(reader).getAsJsonObject();
        } catch (NoSuchFileException missing) {
            return new JsonObject();
        }
    }

    private static Path file() {
        return TrainTemplates.directory().resolve("blueprint_claim_costs.json");
    }

    private BlueprintClaimCosts() {}
}
