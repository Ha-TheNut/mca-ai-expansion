package com.mcaaiexpansion.ai;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import com.mcaaiexpansion.ChatMemoryStore;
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
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A small inner life, so villagers have something of their own to talk about instead of circling the same few fixed
 * facts (their personality, the weather, their dream). Two parts:
 * <ul>
 * <li>a diary of real things that happened to them lately (a fright, a rescue, a gift, something they made, a promise
 * kept, a quest done, a date, mourning at the graveyard), kept for two days;</li>
 * <li>once per in-game day, a few thoughts of their own, written by the AI from that diary and everything else it
 * knows about them: something noticed or done, a small plan or wish, a feeling about someone, an opinion or bit of news.</li>
 * </ul>
 * Thoughts are only made for villagers someone talks to (or knows well and comes near): one small request a day each.
 */
public final class Diary {
    private static final int MAX_ENTRIES = 12, MAX_THOUGHTS = 4, MAX_LENGTH = 200;
    private static final long KEEP = 48000; // two in-game days
    private static final long RETRY = 6000; // a failed request is tried again after 5 minutes

    static final class Entry {
        long at;
        String text;
    }

    static final class Life {
        List<Entry> log = new ArrayList<>();
        long day = -1; // the in-game day the thoughts are for
        List<String> thoughts = new ArrayList<>();
    }

    private static final Map<String, Life> DATA = new ConcurrentHashMap<>();
    private static final Set<UUID> RUNNING = ConcurrentHashMap.newKeySet();
    private static final Map<UUID, Long> TRIED = new ConcurrentHashMap<>();
    private static Path file;
    private static volatile boolean dirty;

    private static final java.util.concurrent.ThreadPoolExecutor WORK = new java.util.concurrent.ThreadPoolExecutor(1, 1, 30,
            java.util.concurrent.TimeUnit.SECONDS, new java.util.concurrent.ArrayBlockingQueue<>(16), r -> {
        Thread t = new Thread(r, "MCA AI Expansion thoughts");
        t.setDaemon(true);
        return t;
    }, new java.util.concurrent.ThreadPoolExecutor.DiscardOldestPolicy());

    private static boolean enabled() {
        return Config.get(Config.LIFE_THOUGHTS::get, true) && Config.get(Config.BRAIN_ENABLED::get, true);
    }

    private static long day(VillagerEntityMCA v) {
        return v.level().getDayTime() / 24000L;
    }

    // ---- the diary ----

    /** Something really happened to this villager (server thread). Written as a note to itself: "Marie gave me 3 roses." */
    public static void add(VillagerEntityMCA v, String text) {
        if (v == null || text == null || text.isBlank() || v.getServer() == null || !enabled() || Ages.babbles(v)) {
            return;
        }
        load(v.getServer());
        long now = v.level().getGameTime();
        Life life = DATA.computeIfAbsent(v.getUUID().toString(), k -> new Life());
        synchronized (life) {
            String t = text.trim();
            if (t.length() > MAX_LENGTH) {
                t = t.substring(0, MAX_LENGTH);
            }
            for (Entry e : life.log) {
                if (e.text.equals(t) && now - e.at < 6000) {
                    return; // the same thing twice in five minutes
                }
            }
            Entry e = new Entry();
            e.at = now;
            e.text = t;
            life.log.add(e);
            prune(life, now);
        }
        dirty = true;
    }

    private static void prune(Life life, long now) {
        life.log.removeIf(e -> now - e.at > KEEP || e.at > now + 1000); // old, or from before a time change
        while (life.log.size() > MAX_ENTRIES) {
            life.log.remove(0);
        }
    }

    private static String ago(long ticks) {
        long min = ticks / 1200;
        if (min < 2) {
            return "just now";
        }
        if (min < 60) {
            return min + " min ago";
        }
        if (ticks < 24000) {
            return "earlier today";
        }
        return "yesterday";
    }

    /** The diary as lines, newest first, or "". */
    private static String log(VillagerEntityMCA v, Life life) {
        long now = v.level().getGameTime();
        StringBuilder sb = new StringBuilder();
        synchronized (life) {
            prune(life, now);
            for (int i = life.log.size() - 1; i >= 0; i--) {
                Entry e = life.log.get(i);
                sb.append("\n- ").append(ago(now - e.at)).append(": ").append(e.text);
            }
        }
        return sb.toString();
    }

    // ---- for the prompt ----

    /** Its recent life and what is on its mind today, for the chat prompt (server thread), or "". Starts today's thoughts if needed. */
    public static String prompt(VillagerEntityMCA v, ServerPlayer p) {
        if (!enabled() || Ages.babbles(v) || v.getServer() == null) {
            return "";
        }
        load(v.getServer());
        Life life = DATA.get(v.getUUID().toString());
        if (life == null || life.day != day(v)) {
            think(v.getServer(), v); // ready for the next reply; yesterday's thoughts until then
        }
        if (life == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        String log = log(v, life);
        if (!log.isEmpty()) {
            sb.append(Prompts.t("diary.lately", "Lately (things that really happened to you):")).append(log);
        }
        List<String> mind;
        synchronized (life) {
            mind = new ArrayList<>(life.thoughts);
        }
        if (!mind.isEmpty() && day(v) - life.day <= 1) {
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append(Prompts.t("diary.mind", "On your mind today (your own thoughts: bring one up now and then when the talk is open, never all at once, and not one you already mentioned):"));
            for (String t : mind) {
                sb.append("\n- ").append(t);
            }
        }
        return sb.toString();
    }

    /** Someone it knows well came near (server thread): have today's thoughts ready before the talk starts. */
    public static void warm(VillagerEntityMCA v, ServerPlayer p, int hearts, boolean family) {
        if (!enabled() || Ages.babbles(v) || v.getServer() == null || !family && hearts < 10) {
            return;
        }
        load(v.getServer());
        Life life = DATA.get(v.getUUID().toString());
        if (life == null || life.day != day(v)) {
            think(v.getServer(), v);
        }
    }

    // ---- today's thoughts ----

    private static void think(MinecraftServer server, VillagerEntityMCA v) {
        UUID id = v.getUUID();
        long now = v.level().getGameTime();
        Long tried = TRIED.get(id);
        if (tried != null && now - tried < RETRY && now >= tried || !RUNNING.add(id)) {
            return;
        }
        TRIED.put(id, now);
        String token = Brain.token();
        if (token == null || token.isBlank()) {
            RUNNING.remove(id);
            return;
        }
        // gather on the server thread
        long today = day(v);
        String vname = v.getName().getString();
        boolean young = Ages.child(v);
        StringBuilder about = new StringBuilder();
        about.append(vname).append(", ").append(young ? "a village child" : "a " + Tools.job(v) + " villager").append(". Personality: ")
                .append(Relations.personality(v)).append('.');
        String traits = Quirks.traits(v);
        if (!traits.isEmpty()) {
            about.append('\n').append(traits);
        }
        String quirks = Quirks.prompt(v);
        if (!quirks.isEmpty()) {
            about.append('\n').append(quirks);
        }
        String family = Relations.familyLine(v, null);
        if (!family.isEmpty()) {
            about.append('\n').append(family.replace("Your other family", "Family").replace("Your family", "Family"));
        }
        Relations.home(v).map(net.conczin.mca.server.world.data.Village::getName).filter(n -> n != null && !n.isBlank())
                .ifPresent(n -> about.append("\nLives in the village of ").append(n).append('.'));
        // the real people and places around it, so its thoughts name those and never made-up ones
        List<String> folk = new ArrayList<>();
        for (VillagerEntityMCA o : v.level().getEntitiesOfClass(VillagerEntityMCA.class, v.getBoundingBox().inflate(64), x -> x != v && x.isAlive())) {
            if (folk.size() >= 12) {
                break;
            }
            folk.add(o.getName().getString() + " (" + (o.isBaby() ? "a child" : Tools.job(o)) + ")");
        }
        about.append("\nNeighbours (the only villagers nearby): ").append(folk.isEmpty() ? "none" : String.join(", ", folk)).append('.');
        String places = Places.describe(v, 8);
        about.append("\nVillage buildings: ").append(places.isEmpty() ? "just houses" : places).append('.');
        if (Beds.homeless(v)) {
            about.append("\nHas no bed or home of their own.");
        }
        Life life = DATA.computeIfAbsent(id.toString(), k -> new Life());
        String log = log(v, life);
        List<String> old;
        synchronized (life) {
            old = new ArrayList<>(life.thoughts);
        }
        String said = recentlySaid(server, id);
        WORK.execute(() -> {
            try {
                String system = Prompts.t("diary.thoughts", "You imagine the inner life of {name}, a villager in a Minecraft village, for today. Write {count}"
                        + " short thoughts that are on {name}'s mind, in first person, each a different kind: (1) something they noticed or did lately, "
                        + "(2) a small plan or wish for the next day or two, (3) a feeling about someone they know (family, a neighbour, a friend), "
                        + "(4) an opinion, a bit of village news or gossip, or something they wonder about. Ground them in the real things given "
                        + "(what happened lately, their job, family, village, quirks), small and ordinary like a real person's day, not dramatic. "
                        + "The personality only colours them a little. Do not invent big events, deaths, or things that would need to have happened in the world. "
                        + "Only name people from the family and neighbours given; never invent anyone (no \"the baker\", \"the farmer's wife\", \"an apprentice\" "
                        + "who is not listed). Places and things in the village only if given (its buildings, their own home and work); no made-up wells, ponds, "
                        + "barrels or shops. Never mention the weather: these thoughts last all day and the weather changes. "
                        + "Avoid what they already talked about recently and yesterday's thoughts: new topics. "
                        + "One thought per line starting with \"- \", each under 25 words. Reply with only the list.", "name", vname, "count", MAX_THOUGHTS)
                        + (young ? " " + Prompts.t("diary.thoughts_child", "They are a child: a child's thoughts (play, friends, animals, being told off, wanting something), nothing romantic.") : "");
                String user = "About " + vname + ":\n" + about
                        + "\n\nWhat really happened lately:" + (log.isEmpty() ? " nothing special." : log)
                        + "\n\nYesterday's thoughts (do not repeat):" + (old.isEmpty() ? " none." : "\n- " + String.join("\n- ", old))
                        + "\n\nWhat " + vname + " said recently (avoid these topics):" + (said.isEmpty() ? " nothing." : said);
                String out = Brain.complete(server, system, user, 300);
                List<String> fresh = new ArrayList<>();
                if (out != null) {
                    for (String line : out.split("\n")) {
                        String t = line.trim();
                        if (!t.startsWith("-") && !t.matches("^\\d[.)].*")) {
                            continue;
                        }
                        t = t.replaceFirst("^(-|\\d[.)])\\s*", "").trim();
                        if (t.length() < 8 || !t.matches("(?s).*[.!?\"')]$")) {
                            continue; // empty or cut off
                        }
                        fresh.add(t.length() > MAX_LENGTH ? t.substring(0, MAX_LENGTH) : t);
                        if (fresh.size() >= MAX_THOUGHTS) {
                            break;
                        }
                    }
                }
                if (fresh.isEmpty()) {
                    McaAiExpansion.LOG.info("[thoughts] {}: no usable thoughts this time", vname);
                    return;
                }
                synchronized (life) {
                    life.thoughts = fresh;
                    life.day = today;
                }
                dirty = true;
                McaAiExpansion.LOG.info("[thoughts] {} (day {}): {}", vname, today, String.join(" | ", fresh));
            } catch (Exception ex) {
                McaAiExpansion.LOG.info("[thoughts] {}: request failed ({})", vname, ex.toString());
            } finally {
                RUNNING.remove(id);
            }
        });
    }

    /** Its last few lines in conversation, so new thoughts do not repeat them. */
    private static String recentlySaid(MinecraftServer server, UUID id) {
        ChatMemoryStore.load(server);
        List<Tuple<String, String>> mem = OpenAIChatAIAccessor.mcaai$memory().get(id);
        if (mem == null) {
            return "";
        }
        List<String> lines = new ArrayList<>();
        synchronized (mem) {
            for (int i = mem.size() - 1; i >= 0 && lines.size() < 6; i--) {
                if ("assistant".equals(mem.get(i).getA())) {
                    String s = Brain.stripActions(mem.get(i).getB()).replaceAll("\\[\\[[^\\]]*\\]\\]", "").trim();
                    if (!s.isEmpty()) {
                        lines.add(s.length() > 160 ? s.substring(0, 160) + "..." : s);
                    }
                }
            }
        }
        return lines.isEmpty() ? "" : "\n- " + String.join("\n- ", lines);
    }

    // ---- saving ----

    public static synchronized void load(MinecraftServer server) {
        if (file != null) {
            return;
        }
        file = server.getWorldPath(LevelResource.ROOT).resolve("data").resolve("mca_ai_expansion_diary.json");
        if (!Files.exists(file)) {
            return;
        }
        try {
            Map<String, Life> d = new Gson().fromJson(Files.readString(file, StandardCharsets.UTF_8), new TypeToken<HashMap<String, Life>>() { }.getType());
            if (d != null) {
                d.values().forEach(l -> {
                    if (l.log == null) {
                        l.log = new ArrayList<>();
                    }
                    if (l.thoughts == null) {
                        l.thoughts = new ArrayList<>();
                    }
                });
                DATA.putAll(d);
            }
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
        Map<String, Life> copy = new HashMap<>();
        DATA.forEach((k, l) -> {
            synchronized (l) {
                Life c = new Life();
                c.log = new ArrayList<>(l.log);
                c.day = l.day;
                c.thoughts = new ArrayList<>(l.thoughts);
                copy.put(k, c);
            }
        });
        com.mcaaiexpansion.Persist.write(file, new Gson().toJson(copy));
    }

    public static Set<UUID> ids() {
        Set<UUID> out = new HashSet<>();
        DATA.keySet().forEach(k -> out.add(UUID.fromString(k)));
        return out;
    }

    public static void forgetVillager(UUID id) {
        TRIED.remove(id);
        if (DATA.remove(id.toString()) != null) {
            dirty = true;
        }
    }

    public static synchronized void reset() {
        DATA.clear();
        TRIED.clear();
        RUNNING.clear();
        file = null;
        dirty = false;
    }

    private Diary() {
    }
}
