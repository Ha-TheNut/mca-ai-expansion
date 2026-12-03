package com.mcaaiexpansion;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Writes the mod's world files in the background, one at a time, atomically (temp file + move). The JSON is built on
 * the server thread by the caller, so only finished text crosses threads.
 */
public final class Persist {
    private static final ExecutorService WRITER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "MCA AI Expansion saver");
        t.setDaemon(true);
        return t;
    });

    public static void write(Path file, String json) {
        if (file == null) {
            return;
        }
        WRITER.execute(() -> {
            try {
                Files.createDirectories(file.getParent());
                Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
                Files.writeString(tmp, json, StandardCharsets.UTF_8);
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (Exception e) {
                McaAiExpansion.LOG.warn("Could not save {}", file, e);
            }
        });
    }

    /** Wait (briefly) for queued writes, e.g. when the server stops. */
    public static void drain() {
        try {
            WRITER.submit(() -> { }).get(10, TimeUnit.SECONDS);
        } catch (Exception ignored) {
            // best effort
        }
    }

    private Persist() {
    }
}
