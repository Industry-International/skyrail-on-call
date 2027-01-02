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
import java.util.List;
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
            if (!Config.current(version)) throw new Config.Conflict();
            if (Config.recoveryRequired()) throw new Config.RollbackFailure(null);
            if (!changes.isEmpty()) write(config, changes, actor, version, allowed);
            else ConfigHistory.recordRejected(actor, "UNCHANGED");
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
        var previous = Config.configuredValues();
        int applied = 0;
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
            if (!sameToml(draft, loaded)) throw new Config.Conflict();
            for (var change : changes) {
                Object value = change.value();
                draft.set(change.field().getPath(), value instanceof Enum<?> option ? option.name() : value);
            }

            var accepted = Config.prepareValues(changes);
            transaction = ConfigHistory.prepare(actor);
            next = stage(target, writer.writeToString(draft).getBytes(StandardCharsets.UTF_8));
            if (!allowed.getAsBoolean()) throw new Config.PermissionDenied();
            if (!Config.current(version)) throw new Config.Conflict();

            // Keep the original TOML intact until all preparatory steps succeed.
            // Runtime readers use the last accepted snapshot until the move succeeds.
            for (var change : changes) {
                applied++;
                Config.apply(change.field(), change.value());
            }
            if (!Config.current(version) || !Arrays.equals(original, readToml(target)))
                throw new Config.Conflict();
            Files.move(next, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            Config.accept(accepted);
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
            if (!restored) Config.freeze();
            if (transaction != null) ConfigHistory.failed(transaction, restored);
            else if (!(failure instanceof Config.Conflict)) ConfigHistory.recordRejected(actor, "PREPARE_FAILED");
            if (!restored) throw new Config.RollbackFailure(failure);
            if (failure instanceof IOException io) throw new UncheckedIOException(io);
            throw (RuntimeException) failure;
        } finally {
            discard(next);
        }
        ConfigHistory.saved(transaction);
    }

    private static byte[] readToml(Path target) throws IOException {
        try (var input = Files.newInputStream(target)) {
            byte[] bytes = input.readNBytes(MAX_TOML_BYTES + 1);
            if (bytes.length > MAX_TOML_BYTES) throw new IOException("common.toml exceeds the transaction size limit");
            return bytes;
        }
    }

    private static boolean sameToml(UnmodifiableCommentedConfig first, UnmodifiableCommentedConfig second) {
        if (first.size() != second.size()) return false;
        for (var entry : first.entrySet()) {
            var key = List.of(entry.getKey());
            if (!second.contains(key) || !Objects.equals(entry.getComment(), second.getComment(key))) return false;
            Object left = entry.getValue();
            Object right = second.get(key);
            if (left instanceof UnmodifiableCommentedConfig a && right instanceof UnmodifiableCommentedConfig b) {
                if (!sameToml(a, b)) return false;
            } else if (!Objects.equals(left, right instanceof Enum<?> option ? option.name() : right)) {
                return false;
            }
        }
        return true;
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
