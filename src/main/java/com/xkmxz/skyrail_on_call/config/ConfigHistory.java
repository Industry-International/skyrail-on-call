package com.xkmxz.skyrail_on_call.config;

import com.google.gson.Gson;
import com.mojang.logging.LogUtils;
import com.xkmxz.skyrail_on_call.Skyrail_on_call;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.fml.loading.FMLPaths;

/** 与 common.toml 同一作用域。文件名和目录只在本地生成。 */
public final class ConfigHistory {
    private static final Gson JSON = new Gson();
    private record Session(UUID id, boolean open) {}

    private static final Object QUEUE_LOCK = new Object();
    private static final ReentrantLock FINAL_WRITE = new ReentrantLock();
    private static volatile Session session = new Session(UUID.randomUUID(), true);

    private static final ThreadPoolExecutor IO = new ThreadPoolExecutor(1, 1, 30, TimeUnit.SECONDS,
        new ArrayBlockingQueue<>(8), task -> {
            var thread = new Thread(task, "Skyrail Config IO");
            thread.setDaemon(true);
            return thread;
        });

    static {
        IO.allowCoreThreadTimeOut(true);
    }

    public static <T> CompletableFuture<T> submit(UUID expected, Supplier<T> work) {
        var task = new Task<>(expected, work, new CompletableFuture<>());
        synchronized (QUEUE_LOCK) {
            try {
                requireSession(expected);
                IO.execute(task);
            } catch (RejectedExecutionException | Config.Conflict failure) {
                task.result.completeExceptionally(failure);
            }
        }
        return task.result;
    }

    private record Task<T>(UUID session, Supplier<T> work, CompletableFuture<T> result) implements Runnable {
        @Override
        public void run() {
            try {
                requireSession(session);
                result.complete(work.get());
            } catch (Throwable error) {
                result.completeExceptionally(error);
            }
        }
    }

    public static UUID session() {
        return session.id;
    }

    public static boolean active(UUID expected) {
        var current = session;
        return current.open && current.id.equals(expected);
    }

    private static void requireSession(UUID expected) {
        if (!active(expected)) throw new Config.Conflict();
    }

    public static void beginSession() {
        switchSession(true);
    }

    public static void endSession() {
        switchSession(false);
    }

    private static void switchSession(boolean open) {
        var cancelled = new ArrayList<Runnable>();
        synchronized (QUEUE_LOCK) {
            session = new Session(session.id, false);
            IO.getQueue().drainTo(cancelled);
        }
        FINAL_WRITE.lock();
        try {
            synchronized (QUEUE_LOCK) {
                session = new Session(UUID.randomUUID(), open);
            }
        } finally {
            FINAL_WRITE.unlock();
        }
        for (var entry : cancelled) ((Task<?>) entry).result.completeExceptionally(new Config.Conflict());
    }

    @FunctionalInterface
    interface FileWrite<T> {
        T run() throws IOException;
    }

    // Call only after preparation and any permission check that needs the server thread.
    static <T> T finalWrite(UUID expected, FileWrite<T> operation) throws IOException {
        FINAL_WRITE.lock();
        try {
            requireSession(expected);
            return operation.run();
        } finally {
            FINAL_WRITE.unlock();
        }
    }

    private static final int LIMIT = 30;
    private static final int MAX_BYTES = 4 * 1024 * 1024;

    public record Actor(String name, UUID id, int permission, String source, String module) {
        public static Actor player(ServerPlayer player, String source, String module) {
            int level = 4;
            while (level > 0 && !player.hasPermissions(level)) level--;
            return new Actor(player.getGameProfile().getName(), player.getUUID(), level, source, module);
        }
    }

    public record Snapshot(Map<String, String> values, TrainGeneration generation) {
        public UUID revision() {
            return UUID.nameUUIDFromBytes(JSON.toJson(this).getBytes(StandardCharsets.UTF_8));
        }
    }

    public static UUID currentRevision() {
        return Config.version("all").revision();
    }

    private record Backup(int format, String time, Actor actor, Snapshot snapshot) {}
    private record Event(String time, Actor actor, String result, String backup, UUID before, UUID after,
                         Map<String, List<String>> changes) {}
    record Transaction(Actor actor, String backup, Snapshot before) {}

    private static Path root() {
        return FMLPaths.CONFIGDIR.get().resolve(Skyrail_on_call.ID).resolve("administration");
    }

    public static Snapshot capture() {
        var values = new TreeMap<String, String>();
        for (var field : Config.remoteFields()) {
            Object value = Config.configured(field);
            values.put(String.join(".", field.getPath()), value instanceof Enum<?> e ? e.name() : value.toString());
        }
        return new Snapshot(values, Config.configuredGeneration());
    }

    private static List<Path> backups() throws IOException {
        Path directory = root().resolve("backups");
        if (Files.notExists(directory)) return List.of();
        try (var stream = Files.list(directory)) {
            return stream.filter(path -> path.getFileName().toString().matches("[0-9]{13}-[0-9a-f-]{36}\\.json"))
                .filter(path -> Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))
                .sorted(Comparator.reverseOrder()).toList();
        }
    }

    private static String key(Path file) {
        String name = file.getFileName().toString();
        return name.substring(0, name.length() - 5);
    }

    static Transaction prepare(Actor actor, UUID session) {
        Snapshot before = capture();
        Instant now = Instant.now();
        byte[] bytes = JSON.toJson(new Backup(1, now.toString(), actor, before))
            .getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_BYTES) throw new IllegalStateException("Configuration backup too large");
        String id = now.toEpochMilli() + "-" + UUID.nameUUIDFromBytes(bytes);
        try {
            Path directory = Files.createDirectories(root().resolve("backups"));
            Path temp = Files.createTempFile(directory, "config-", ".tmp");
            try {
                Files.write(temp, bytes);
                finalWrite(session, () -> {
                    Files.move(temp, directory.resolve(id + ".json"), StandardCopyOption.ATOMIC_MOVE);
                    append(new Event(now.toString(), actor, "PREPARED", id, before.revision(), null, Map.of()));
                    return null;
                });
            } finally {
                Files.deleteIfExists(temp);
            }
            return new Transaction(actor, id, before);
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    private static Map<String, String> flatten(Snapshot snapshot) {
        var values = new TreeMap<>(snapshot.values);
        snapshot.generation.packs().forEach((id, weight) -> values.put("pack." + id, weight.toString()));
        snapshot.generation.groups().forEach((id, weight) -> values.put("group." + id, weight.toString()));
        return values;
    }

    static void saved(Transaction transaction) {
        Snapshot after = capture();
        var old = flatten(transaction.before);
        var next = flatten(after);
        var changes = new TreeMap<String, List<String>>();
        var keys = new java.util.TreeSet<>(old.keySet());
        keys.addAll(next.keySet());
        for (String key : keys) {
            String from = old.getOrDefault(key, "—");
            String to = next.getOrDefault(key, "—");
            if (!from.equals(to)) changes.put(key, List.of(from, to));
        }
        try {
            append(new Event(Instant.now().toString(), transaction.actor, "SAVED", transaction.backup,
                transaction.before.revision(), after.revision(), changes));
        } catch (IOException | RuntimeException error) {
            LogUtils.getLogger().error("Could not record completed configuration save backup={}", transaction.backup, error);
        }
    }

    static void prune(UUID session) {
        try {
            var files = backups();
            for (int i = LIMIT; i < files.size(); i++) {
                Path file = files.get(i);
                finalWrite(session, () -> Files.deleteIfExists(file));
            }
        } catch (Config.Conflict closing) {
            // Leave retention work to a later save.
        } catch (IOException | RuntimeException error) {
            LogUtils.getLogger().warn("Could not prune configuration backups", error);
        }
    }

    static void failed(UUID session, Transaction transaction, boolean restored) {
        String reason = restored ? "FAILED_RESTORED" : "ROLLBACK_FAILED";
        try {
            finalWrite(session, () -> {
                append(new Event(Instant.now().toString(), transaction.actor, reason, transaction.backup,
                    transaction.before.revision(), restored ? transaction.before.revision() : null, Map.of()));
                return null;
            });
        } catch (Config.Conflict closing) {
            // The configuration session has closed.
        } catch (IOException | RuntimeException error) {
            LogUtils.getLogger().error("Configuration {} backup={}", reason, transaction.backup, error);
        }
    }

    public static void rejected(UUID session, Actor actor, String reason) {
        submit(session, () -> {
            recordRejected(session, actor, reason);
            return null;
        }).exceptionally(error -> {
            if (!(error instanceof Config.Conflict))
                LogUtils.getLogger().warn("Could not queue configuration audit result {} for {}", reason, actor);
            return null;
        });
    }

    static void recordRejected(UUID session, Actor actor, String reason) {
        try {
            finalWrite(session, () -> {
                append(new Event(Instant.now().toString(), actor, reason, null, null, null, Map.of()));
                return null;
            });
        } catch (Config.Conflict closing) {
            // The configuration session has closed.
        } catch (IOException | RuntimeException error) {
            LogUtils.getLogger().error("Could not record configuration result {} for {}", reason, actor, error);
        }
    }

    private static void append(Event event) throws IOException {
        Path directory = Files.createDirectories(root().resolve("audit"));
        Path file = directory.resolve(event.time.substring(0, 10) + ".log");
        Files.writeString(file, JSON.toJson(event) + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    }

    public static Snapshot load(String id) {
        try {
            Path file = backups().stream().limit(LIMIT).filter(path -> key(path).equals(id))
                .findFirst().orElseThrow(IllegalArgumentException::new);
            if (Files.size(file) > MAX_BYTES) throw new IllegalArgumentException();
            byte[] bytes = Files.readAllBytes(file);
            if (!id.substring(14).equals(UUID.nameUUIDFromBytes(bytes).toString())) throw new IllegalArgumentException();
            var backup = JSON.fromJson(new String(bytes, StandardCharsets.UTF_8), Backup.class);
            if (backup.format != 1 || backup.snapshot == null) throw new IllegalArgumentException();
            return backup.snapshot;
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    public static Map<String, String> list() {
        try {
            var result = new LinkedHashMap<String, String>();
            for (Path file : backups().stream().limit(LIMIT).toList()) {
                String id = key(file);
                result.put(id, Instant.ofEpochMilli(Long.parseLong(id.substring(0, 13))).toString());
            }
            return result;
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    /** 从文件尾部按块取最近记录，限制每次读取的字节数。 */
    public static List<String> recent() {
        Path directory = root().resolve("audit");
        if (Files.notExists(directory)) return List.of();
        var rows = new ArrayList<String>();
        int remaining = 1024 * 1024;
        try (var files = Files.list(directory)) {
            for (var path : files.filter(p -> p.getFileName().toString().matches("[0-9]{4}-[0-9]{2}-[0-9]{2}\\.log"))
                .filter(p -> Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS))
                .sorted(Comparator.reverseOrder()).limit(LIMIT).toList()) {
                try (var file = new java.io.RandomAccessFile(path.toFile(), "r")) {
                    int length = (int) Math.min(remaining, file.length());
                    long offset = file.length() - length;
                    file.seek(offset);
                    byte[] data = new byte[length];
                    file.readFully(data);
                    remaining -= length;
                    var lines = new String(data, StandardCharsets.UTF_8).split("\n");
                    for (int i = lines.length - 1; i >= (offset == 0 ? 0 : 1); i--) {
                        if (!lines[i].isBlank()) rows.add(lines[i]);
                        if (rows.size() == LIMIT) return rows;
                    }
                    if (remaining == 0) break;
                }
            }
            return rows;
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    public static String debugText(String module) {
        var text = new StringBuilder();
        if (module.equals("audit")) {
            text.append("配置审计 / UTC\n");
            recent().forEach(entry -> text.append(entry).append('\n'));
        } else {
            text.append("配置备份 / UTC\nrevision=").append(currentRevision()).append('\n');
            list().forEach((id, time) -> text.append(time).append(" backup=").append(id).append('\n'));
        }
        return text.append("=== END ===\n").toString();
    }

    public static Map<String, String> audit() {
        var result = new LinkedHashMap<String, String>();
        for (String row : recent()) {
            try {
                var event = JSON.fromJson(row, Event.class);
                if ("PREPARED".equals(event.result)) continue;
                String summary = event.time + " " + event.actor.name + " " + event.actor.module + " " + event.result;
                if (!event.changes.isEmpty()) {
                    var first = event.changes.entrySet().iterator().next();
                    summary += " " + first.getKey() + " " + String.join(" → ", first.getValue());
                    if (event.changes.size() > 1) summary += " +" + (event.changes.size() - 1);
                }
                result.put(Integer.toString(result.size()), summary.substring(0, Math.min(128, summary.length())));
            } catch (RuntimeException invalid) {
                LogUtils.getLogger().warn("Skipping malformed configuration audit entry", invalid);
            }
        }
        return result;
    }

    private ConfigHistory() {}
}
