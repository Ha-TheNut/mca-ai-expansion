package com.mcaaiexpansion.ai;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.reflect.TypeToken;
import com.mcaaiexpansion.Config;
import com.mcaaiexpansion.McaAiExpansion;
import com.mcaaiexpansion.mixin.OpenAIChatAIAccessor;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Tuple;
import net.minecraft.world.level.storage.LevelResource;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Lasting memories of a relationship. Conversation memory is short (a few thousand characters, forgotten after days
 * apart); a villager's spouse, family and the people it talks with a lot also get a few lines that last: key moments,
 * promises, what they told each other, inside jokes, how things changed. Every few exchanges the AI rewrites them from
 * the recent conversation (one small extra request, no tools). Always in the prompt when that person talks to the
 * villager, never shown to anyone else. Saved in world/data/mca_ai_expansion_bonds.json.
 */
public final class Bonds {
    public static final class Bond {
        public String name;        // the player's name, for the file
        public int talks;          // exchanges so far
        public String memories = "";
        public long updated;       // game time of the last rewrite
        public int version;        // 2 = written with the clean-up rules
    }

    /** villager -> player -> bond */
    private static final Map<String, Map<String, Bond>> BONDS = new ConcurrentHashMap<>();
    private static final java.util.Set<String> RUNNING = ConcurrentHashMap.newKeySet();
    private static Path file;
    private static volatile boolean dirty;

    private static final java.util.concurrent.ThreadPoolExecutor WORK = new java.util.concurrent.ThreadPoolExecutor(1, 1, 30,
            java.util.concurrent.TimeUnit.SECONDS, new java.util.concurrent.ArrayBlockingQueue<>(16), r -> {
        Thread t = new Thread(r, "MCA AI Expansion memories");
        t.setDaemon(true);
        return t;
    }, new java.util.concurrent.ThreadPoolExecutor.DiscardOldestPolicy());

    private static boolean enabled() {
        return Config.get(Config.MEMORY_BONDS::get, true);
    }

    /** For the prompt: what this villager lastingly remembers about this player, or "". */
    public static String recall(VillagerEntityMCA v, ServerPlayer p) {
        if (!enabled()) {
            return "";
        }
        Bond b = get(v.getUUID(), p.getUUID());
        if (b == null || b.memories == null || b.memories.isBlank()) {
            return "";
        }
        if (b.version < 2 && v.getServer() != null) {
            rewrite(v.getServer(), v, p, b); // memories from older versions: cleaned up once
        }
        return "What you remember about " + p.getScoreboardName() + " from your time together (lasting memories, yours alone):\n" + b.memories.trim();
    }

    /** One exchange happened (server thread, after it was stored): count it, and now and then rewrite the memories. */
    public static void exchanged(MinecraftServer server, VillagerEntityMCA v, ServerPlayer p) {
        if (!enabled()) {
            return;
        }
        load(server);
        Bond b = BONDS.computeIfAbsent(v.getUUID().toString(), k -> new ConcurrentHashMap<>())
                .computeIfAbsent(p.getUUID().toString(), k -> new Bond());
        b.name = p.getScoreboardName();
        b.talks++;
        dirty = true;
        boolean close = Relations.family(v, p) != null;
        boolean often = b.talks >= Config.get(Config.MEMORY_BONDS_MIN_TALKS::get, 20);
        int every = Config.get(Config.MEMORY_BONDS_EVERY::get, 10);
        if ((close || often) && b.talks % every == 0) {
            rewrite(server, v, p, b);
        }
    }

    private static void rewrite(MinecraftServer server, VillagerEntityMCA v, ServerPlayer p, Bond b) {
        if (Ages.babbles(v)) {
            return; // nothing a baby said is worth an AI summary
        }
        String key = v.getUUID() + "/" + p.getUUID();
        if (!RUNNING.add(key)) {
            return;
        }
        // gather on the server thread: who they are to each other, and the recent talk between them
        String vname = v.getName().getString();
        String pname = p.getScoreboardName();
        String rel = Relations.family(v, p);
        int hearts = Relations.hearts(v, p);
        String about = vname + ", a " + Tools.job(v) + " villager, personality " + Relations.personality(v);
        String facts = "Facts true right now (memories must not contradict them): " + (Beds.homeless(v) ? vname + " has no bed or home of their own" : vname + " has a bed and a home")
                + "; job: " + Tools.job(v) + (rel != null ? "; " + pname + " is " + rel.replace("your ", vname + "'s ") : "") + ".";
        String family = Relations.familyLine(v, null);
        if (!family.isEmpty()) {
            facts += " " + family.replace("Your family", vname + "'s family");
        }
        final String factsLine = facts;
        String talk = recent(v, pname, vname);
        String old = b.memories == null ? "" : b.memories;
        long now = v.level().getGameTime();
        WORK.execute(() -> {
            try {
                if (talk.isBlank() && b.version >= 2) {
                    return; // nothing new (a clean-up of old memories still goes ahead)
                }
                int chars = Config.get(Config.MEMORY_BONDS_CHARS::get, 700);
                String system = Prompts.t("memories.rewrite", "You keep the lasting memories of {about} about {player}{relation}, whom {name} feels {feeling}"
                        + " about. Keep only what is significant and worth remembering for weeks: milestones and family events, adventures and moments shared, "
                        + "promises made or kept, gifts that meant something, what {player} told about themselves, how you feel about each other, running jokes. "
                        + "Drop errands and tasks that are finished, small talk, and anything no longer true (the facts given override old memories). Keep an honest, "
                        + "balanced tone: good memories as well as hard ones, not every line coloured by the personality. Write in first person as {name}, one short memory per line starting with \"- \", at most 10 lines and {chars}"
                        + " characters in all. Reply with only the list.", "about", about, "player", pname, "relation", rel != null ? " (" + rel.replace("your ", vname + "'s ") + ")" : "",
                        "name", vname, "feeling", Relations.heartsWords(hearts), "chars", chars);
                String user = factsLine + "\n\nCurrent memories:\n" + (old.isBlank() ? "(none yet)" : old) + "\n\nRecent conversation:\n" + (talk.isBlank() ? "(none)" : talk);
                String out = Brain.complete(server, system, user, 400);
                if (out == null || out.isBlank()) {
                    return;
                }
                String clean = out.trim();
                int lastLine = clean.lastIndexOf('\n');
                String tail = clean.substring(lastLine + 1).trim();
                if (!tail.isEmpty() && !tail.matches("(?s).*[.!?\"')]$") && lastLine > 0) {
                    clean = clean.substring(0, lastLine).trim(); // the last memory was cut off: drop it
                } else if (lastLine < 0 && !tail.matches("(?s).*[.!?\"')]$")) {
                    return; // one cut-off line: keep the old memories
                }
                if (clean.length() > chars + 200) {
                    clean = clean.substring(0, chars + 200);
                }
                String fin = clean;
                server.execute(() -> {
                    b.memories = fin;
                    b.version = 2;
                    b.updated = now;
                    dirty = true;
                    McaAiExpansion.LOG.info("[memories] {} about {}: rewritten ({} characters)", vname, pname, fin.length());
                });
            } catch (Throwable t) {
                McaAiExpansion.LOG.warn("Could not update lasting memories for {} about {}: {}", vname, pname, t.toString());
            } finally {
                RUNNING.remove(key);
            }
        });
    }

    /** The recent conversation between the two, as "Name: ..." / "Me: ..." lines. */
    private static String recent(VillagerEntityMCA v, String pname, String vname) {
        List<Tuple<String, String>> mem = OpenAIChatAIAccessor.mcaai$memory().get(v.getUUID());
        if (mem == null) {
            return "";
        }
        List<Tuple<String, String>> copy;
        synchronized (mem) {
            copy = List.copyOf(mem);
        }
        StringBuilder sb = new StringBuilder();
        boolean mine = false;
        for (Tuple<String, String> t : copy) {
            String s = t.getB() == null ? "" : t.getB().trim();
            if ("user".equals(t.getA())) {
                mine = s.startsWith(pname + ":") || s.startsWith(pname + " (") || s.startsWith("(") && s.contains(pname);
                if (mine && !s.startsWith("(Not a player message:") && !s.startsWith("(Greeting:")) {
                    sb.append(s).append("\n");
                }
            } else if (mine) {
                String r = Brain.stripActions(s);
                if (!r.isEmpty()) {
                    sb.append("Me (").append(vname).append("): ").append(r).append("\n");
                }
            }
        }
        return sb.toString();
    }

    private static Bond get(UUID villager, UUID player) {
        Map<String, Bond> m = BONDS.get(villager.toString());
        return m == null ? null : m.get(player.toString());
    }

    // ---- saving ----

    public static synchronized void load(MinecraftServer server) {
        if (file != null) {
            return;
        }
        file = server.getWorldPath(LevelResource.ROOT).resolve("data").resolve("mca_ai_expansion_bonds.json");
        if (!Files.exists(file)) {
            return;
        }
        try {
            Map<String, Map<String, Bond>> data = new Gson().fromJson(Files.readString(file, StandardCharsets.UTF_8),
                    new TypeToken<HashMap<String, HashMap<String, Bond>>>() { }.getType());
            if (data != null) {
                data.forEach((v, m) -> BONDS.put(v, new ConcurrentHashMap<>(m)));
            }
            McaAiExpansion.LOG.info("Loaded lasting memories for {} villagers", BONDS.size());
        } catch (Exception ex) {
            McaAiExpansion.LOG.warn("Could not read {}", file, ex);
        }
    }

    public static void flush(MinecraftServer server) {
        if (!dirty || server == null) {
            return;
        }
        dirty = false;
        load(server);
        try {
            com.mcaaiexpansion.Persist.write(file, new Gson().toJson(BONDS));
        } catch (Exception ex) {
            McaAiExpansion.LOG.warn("Could not save lasting memories", ex);
        }
    }

    public static void forgetVillager(UUID id) {
        if (BONDS.remove(id.toString()) != null) {
            dirty = true;
        }
    }

    public static java.util.Set<UUID> ids() {
        java.util.Set<UUID> out = new java.util.HashSet<>();
        for (String s : BONDS.keySet()) {
            try {
                out.add(UUID.fromString(s));
            } catch (IllegalArgumentException ignored) {
            }
        }
        return out;
    }

    public static synchronized void reset() {
        BONDS.clear();
        RUNNING.clear();
        file = null;
        dirty = false;
    }

    private Bonds() {
    }
}
