package com.xkmxz.skyrail_on_call.config;

import com.electronwill.nightconfig.core.CommentedConfig;
import com.electronwill.nightconfig.core.UnmodifiableCommentedConfig;
import com.electronwill.nightconfig.core.io.ParsingException;
import com.electronwill.nightconfig.toml.TomlParser;
import com.electronwill.nightconfig.toml.TomlWriter;
import com.mojang.logging.LogUtils;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.locks.Lock;
import java.util.function.BooleanSupplier;
import net.neoforged.fml.config.ModConfig;

final class ConfigTransaction {
    private static final int MAX_TOML_BYTES = 4 * 1024 * 1024;

    // FML 4.0 uses this lock for file watcher reloads. Fail before touching disk if it is unavailable.
    private static Lock fileLock(ModConfig config) {
        try {
            var field = ModConfig.class.getDeclaredField("lock");
            if (!field.trySetAccessible()) throw new IllegalStateException("Cannot access the NeoForge config lock");
            return (Lock) field.get(config);
        } catch (ReflectiveOperationException error) {
            throw new IllegalStateException("Cannot coordinate with the NeoForge config watcher", error);
        }
    }

    static Config.Version commit(List<Config.Change> changes, ConfigHistory.Actor actor,
                       Config.Version version, BooleanSupplier allowed) {
        if (!allowed.getAsBoolean()) throw new Config.PermissionDenied();
        ModConfig config = Objects.requireNonNull(Config.fileConfig(), "Common config is not loaded");
        var lock = fileLock(config);
        lock.lock();
        try {
            if (Config.isStale(version)) throw new Config.Conflict();
            if (Config.recoveryRequired()) throw new Config.RollbackFailure(null);
            if (!changes.isEmpty()) write(config, changes, actor, version, allowed);
            else ConfigHistory.recordRejected(version.session(), actor, "UNCHANGED");
            return Config.resultVersion(version);
        } finally {
            lock.unlock();
        }
    }

    private static void write(ModConfig config, List<Config.Change> changes, ConfigHistory.Actor actor,
                              Config.Version version, BooleanSupplier allowed) {
        Path target = config.getFullPath();
        Path next = null;
        ConfigHistory.Transaction transaction = null;
        try {
            byte[] original = readToml(target);
            CommentedConfig draft;
            try {
                draft = new TomlParser().parse(new ByteArrayInputStream(original));
            } catch (ParsingException editing) {
                throw new Config.Conflict();
            }
            var loaded = Objects.requireNonNull(config.getLoadedConfig()).config();
            // Compare all values and comments, including settings outside the remote registry.
            var writer = new TomlWriter();
            if (Config.loadedValuesChanged() || differsFromLoaded(draft, loaded)) throw new Config.Conflict();
            for (var change : changes) {
                Object value = change.value();
                draft.set(change.field().getPath(), value instanceof Enum<?> option ? option.name() : value);
            }

            var accepted = Config.prepareValues(changes);
            transaction = ConfigHistory.prepare(actor, version.session());
            next = stage(target, writer.writeToString(draft).getBytes(StandardCharsets.UTF_8));
            if (!allowed.getAsBoolean()) throw new Config.PermissionDenied();
            Path staged = next;
            var history = transaction;
            ConfigHistory.finalWrite(version.session(), () -> {
                if (Config.revisionChanged(version)) throw new Config.Conflict();
                replace(target, staged, original, changes, accepted);
                ConfigHistory.saved(history);
                return null;
            });
        } catch (IOException | RuntimeException failure) {
            if (transaction != null) {
                ConfigHistory.failed(version.session(), transaction, !(failure instanceof Config.RollbackFailure));
            } else if (!(failure instanceof Config.Conflict)) {
                ConfigHistory.recordRejected(version.session(), actor, "PREPARE_FAILED");
            }
            if (failure instanceof IOException io) throw new UncheckedIOException(io);
            throw (RuntimeException) failure;
        } finally {
            discard(next);
        }
        ConfigHistory.prune(version.session());
    }

    private static void replace(Path target, Path staged, byte[] original, List<Config.Change> changes,
                                Config.Values accepted) throws IOException {
        var previous = Config.configuredValues();
        int applied = 0;
        try {
            for (var change : changes) {
                applied++;
                Config.apply(change.field(), change.value());
            }
            if (!Arrays.equals(original, readToml(target))) throw new Config.Conflict();
            Files.move(staged, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException | RuntimeException failure) {
            boolean restored = true;
            while (applied > 0) {
                var change = changes.get(--applied);
                try {
                    Config.apply(change.field(), previous.get(change.field()));
                } catch (RuntimeException error) {
                    restored = false;
                    if (error != failure) failure.addSuppressed(error);
                }
            }
            if (!restored) {
                Config.freeze();
                throw new Config.RollbackFailure(failure);
            }
            throw failure;
        }
        Config.accept(accepted);
    }

    static Map<String, Object> readStaged() {
        ModConfig config = Objects.requireNonNull(Config.fileConfig(), "Common config is not loaded");
        Path file = config.getFullPath().resolveSibling("common-import.toml");
        try {
            var parsed = new TomlParser().parse(new ByteArrayInputStream(readToml(file)));
            var values = new LinkedHashMap<String, Object>();
            flatten(parsed, List.of(), values);
            return values;
        } catch (ParsingException error) {
            throw new IllegalArgumentException("Invalid common-import.toml", error);
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    private static void flatten(UnmodifiableCommentedConfig config, List<String> prefix, Map<String, Object> values) {
        if (prefix.size() > 2) throw new IllegalArgumentException("Unexpected configuration nesting");
        for (var entry : config.entrySet()) {
            if (entry.getKey().contains(".")) throw new IllegalArgumentException("Unexpected configuration key");
            var path = new java.util.ArrayList<>(prefix);
            path.add(entry.getKey());
            if (entry.getValue() instanceof UnmodifiableCommentedConfig table) {
                if (table.size() == 0) throw new IllegalArgumentException("Empty configuration table");
                flatten(table, path, values);
            } else {
                values.put(String.join(".", path), entry.getValue());
            }
        }
    }

    private static byte[] readToml(Path target) throws IOException {
        try (var input = Files.newInputStream(target)) {
            byte[] bytes = input.readNBytes(MAX_TOML_BYTES + 1);
            if (bytes.length > MAX_TOML_BYTES) throw new IOException(target.getFileName() + " exceeds the transaction size limit");
            return bytes;
        }
    }

    private static boolean differsFromLoaded(UnmodifiableCommentedConfig first, UnmodifiableCommentedConfig second) {
        if (first.size() != second.size()) return true;
        for (var entry : first.entrySet()) {
            var key = List.of(entry.getKey());
            if (!second.contains(key) || !Objects.equals(entry.getComment(), second.getComment(key))) return true;
            Object left = entry.getValue();
            Object right = second.get(key);
            if (left instanceof UnmodifiableCommentedConfig a && right instanceof UnmodifiableCommentedConfig b) {
                if (differsFromLoaded(a, b)) return true;
            } else if (!Objects.equals(left, right instanceof Enum<?> option ? option.name() : right)) {
                return true;
            }
        }
        return false;
    }

    private static Path stage(Path target, byte[] bytes) throws IOException {
        if (bytes.length > MAX_TOML_BYTES) throw new IOException("Updated common.toml exceeds the transaction size limit");
        Path file = Files.createTempFile(target.getParent(), "common-pending-", ".tmp");
        boolean ready = false;
        try {
            Files.write(file, bytes);
            try (var channel = FileChannel.open(file, StandardOpenOption.WRITE)) {
                channel.force(true);
            }
            ready = true;
            return file;
        } finally {
            if (!ready) discard(file);
        }
    }

    private static void discard(Path file) {
        if (file == null) return;
        try {
            Files.deleteIfExists(file);
        } catch (IOException | RuntimeException error) {
            LogUtils.getLogger().warn("Could not remove configuration temporary file {}", file, error);
        }
    }

    private ConfigTransaction() {}
}
