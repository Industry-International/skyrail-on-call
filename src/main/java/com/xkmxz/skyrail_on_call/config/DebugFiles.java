package com.xkmxz.skyrail_on_call.config;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

public final class DebugFiles {
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss-SSS");

    public static Path save(String side, String module, String report) {
        return save(side, module, report, null);
    }

    public static Path save(String side, String module, String report, java.util.UUID session) {
        try {
            Path directory = Files.createDirectories(CacheDirectories.debug());
            Path temp = Files.createTempFile(directory, "skyrail-" + side + "-" + module + "-" + DATE.format(LocalDateTime.now()) + "-", ".tmp");
            try {
                Files.writeString(temp, report);
                Path target = temp.resolveSibling(temp.getFileName().toString().replace(".tmp", ".log"));
                return session == null ? Files.move(temp, target)
                    : ConfigHistory.finalWrite(session, () -> Files.move(temp, target));
            } finally {
                Files.deleteIfExists(temp);
            }
        } catch (IOException error) {
            throw new java.io.UncheckedIOException(error);
        }
    }

    private DebugFiles() {}
}
