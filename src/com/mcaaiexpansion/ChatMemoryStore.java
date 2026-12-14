package com.mcaaiexpansion;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.Tuple;
import net.minecraft.world.level.storage.LevelResource;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Villager conversation memory saved with the world (world/data/mca_ai_expansion_chat_memory.json). The memory itself
 * lives in MCA's static per-villager map (OpenAIChatAI.memory / lastInteractions); this loads it once after a restart
 * and writes it after every answer.
 */
public final class ChatMemoryStore {
    private static final Object LOCK = new Object();
    private static final String FILE = "mca_ai_expansion_chat_memory.json";
    private static final String OLD_FILE = "nuttier_mca_chat_memory.json"; // The Nuttier Pack's earlier fix
    private static Path file;

    public static void load(MinecraftServer server) {
        if (!Config.get(Config.MEMORY_PERSIST::get, true)) {
            return;
        }
        synchronized (LOCK) {
            if (file != null) {
                return;
            }
            Path data = server.getWorldPath(LevelResource.ROOT).resolve("data");
            file = data.resolve(FILE);
            Path from = Files.exists(file) ? file : data.resolve(OLD_FILE);
            if (!Files.exists(from)) {
                return;
            }
            try {
                Map<UUID, List<Tuple<String, String>>> memory = com.mcaaiexpansion.ChatMemory.memory();
                JsonObject root = JsonParser.parseString(Files.readString(from, StandardCharsets.UTF_8)).getAsJsonObject();
                int n = 0;
                for (Map.Entry<String, JsonElement> e : root.getAsJsonObject("memory").entrySet()) {
                    List<Tuple<String, String>> lines = new LinkedList<>();
                    for (JsonElement l : e.getValue().getAsJsonArray()) {
                        JsonArray pair = l.getAsJsonArray();
                        lines.add(new Tuple<>(pair.get(0).getAsString(), pair.get(1).getAsString()));
                    }
                    memory.merge(UUID.fromString(e.getKey()), lines, (now, saved) -> {
                        saved.addAll(now); // something was already noted since the start: it comes after what was saved
                        return saved;
                    });
                    n++;
                }
                for (Map.Entry<String, JsonElement> e : root.getAsJsonObject("last").entrySet()) {
                    com.mcaaiexpansion.ChatMemory.lastInteractions().putIfAbsent(UUID.fromString(e.getKey()), e.getValue().getAsLong());
                }
                McaAiExpansion.LOG.info("Loaded chat memory for {} villagers from {}", n, from.getFileName());
            } catch (Exception ex) {
                McaAiExpansion.LOG.warn("Could not read {}", from, ex);
            }
        }
    }

    /** One background thread for file writes (never on the server thread, never two writes at once). */
    private static final java.util.concurrent.ExecutorService WRITER = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "MCA AI Expansion saver");
        t.setDaemon(true);
        return t;
    });

    /**
     * Save the memory. MCA's maps are plain HashMaps that the server thread changes, so the snapshot is taken on the
     * server thread; only the finished JSON is written in the background.
     */
    public static void save(MinecraftServer server) {
        if (server == null || file == null) {
            return;
        }
        server.execute(() -> {
            JsonObject root;
            try {
                root = snapshot();
            } catch (Exception ex) {
                McaAiExpansion.LOG.warn("Could not snapshot chat memory", ex);
                return;
            }
            Path target = file;
            String json = new Gson().toJson(root);
            Persist.write(target, json);
        });
    }

    private static JsonObject snapshot() {
        JsonObject mem = new JsonObject();
        for (Map.Entry<UUID, List<Tuple<String, String>>> e : com.mcaaiexpansion.ChatMemory.memory().entrySet()) {
            JsonArray lines = new JsonArray();
            for (Tuple<String, String> t : List.copyOf(e.getValue())) {
                JsonArray pair = new JsonArray();
                pair.add(t.getA());
                pair.add(t.getB());
                lines.add(pair);
            }
            mem.add(e.getKey().toString(), lines);
        }
        JsonObject last = new JsonObject();
        for (Map.Entry<UUID, Long> e : com.mcaaiexpansion.ChatMemory.lastInteractions().entrySet()) {
            last.addProperty(e.getKey().toString(), e.getValue());
        }
        JsonObject root = new JsonObject();
        root.add("memory", mem);
        root.add("last", last);
        return root;
    }

    private static void write(Path target, String json) {
        if (target == null) {
            return;
        }
        try {
            Files.createDirectories(target.getParent());
            Path tmp = target.resolveSibling(FILE + ".tmp");
            Files.writeString(tmp, json, StandardCharsets.UTF_8);
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (Exception ex) {
            McaAiExpansion.LOG.warn("Could not save chat memory", ex);
        }
    }

    /** World closed: forget the file so the next world loads its own. */
    public static void reset() {
        synchronized (LOCK) {
            file = null;
            ChatMemory.reset();
        }
    }

    private ChatMemoryStore() {
    }
}
