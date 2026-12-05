package com.mcaaiexpansion.ai;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * What is on a villager's mind from other addons' scripted chatter (Townstead's "no rod in my pack", "I'm starving"...):
 * with the AI on, those lines no longer go to chat on a timer; the villager knows them and brings them up in its own
 * words when someone talks to it. Kept for a while, the newest few.
 */
public final class Concerns {
    private static final long KEEP_MS = 20 * 60 * 1000L;
    private static final int MAX = 4;

    private record Note(String text, long at) {
    }

    private static final Map<UUID, Deque<Note>> NOTES = new ConcurrentHashMap<>();

    public static void note(UUID villager, String text) {
        if (villager == null || text == null || text.isBlank()) {
            return;
        }
        String t = Emotes.strip(text).replaceAll("§.", "").trim();
        Deque<Note> d = NOTES.computeIfAbsent(villager, k -> new ArrayDeque<>());
        synchronized (d) {
            d.removeIf(n -> n.text().equals(t));
            d.addLast(new Note(t, System.currentTimeMillis()));
            while (d.size() > MAX) {
                d.removeFirst();
            }
        }
    }

    /** For the prompt, or "". */
    public static String prompt(UUID villager) {
        Deque<Note> d = NOTES.get(villager);
        if (d == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        long now = System.currentTimeMillis();
        synchronized (d) {
            d.removeIf(n -> now - n.at() > KEEP_MS);
            for (Note n : d) {
                sb.append(sb.length() == 0 ? "" : " / ").append(n.text());
            }
        }
        return sb.length() == 0 ? "" : Prompts.t("addons.concerns", "On your mind lately (your own thoughts, as you might have said them; bring them up in your own words "
                + "when it fits, for example ask for help with them): {thoughts}", "thoughts", sb.toString());
    }

    // ---- lines other addons write as plain text (Townstead's story villagers calling the player over) ----

    private static final Map<UUID, String> REPLIES = new ConcurrentHashMap<>();
    private static final Map<String, Long> SAID = new ConcurrentHashMap<>();

    /** The AI's own reply about to go out through MCA's chat (so it is not taken for another addon's line). */
    public static void ownReply(UUID villager, String text) {
        if (villager != null && text != null) {
            REPLIES.put(villager, text.trim());
        }
    }

    public static boolean isOwnReply(UUID villager, String text) {
        String r = REPLIES.get(villager);
        return r != null && text != null && (text.contains(r) || r.contains(text.trim()));
    }

    /**
     * Another addon's plain-text line to a player (not MCA's keyed lines, not ours): said by the villager in its own words
     * instead, at most once a minute per villager and player; otherwise kept in mind. Server thread.
     */
    public static void restate(net.conczin.mca.entity.VillagerEntityMCA v, net.minecraft.server.level.ServerPlayer p, String text) {
        String t = Emotes.strip(text).replaceAll("§.", "").trim();
        if (t.isEmpty()) {
            return;
        }
        String key = v.getUUID() + "/" + p.getUUID();
        long now = System.currentTimeMillis();
        Long last = SAID.get(key);
        if (last != null && now - last < 60_000) {
            note(v.getUUID(), t);
            return;
        }
        SAID.put(key, now);
        Brain.event(p, v, "You want to say this to " + p.getScoreboardName() + " right now: \"" + t + "\" Say it in your own words, briefly, keeping "
                + "what it means (if you are calling them over for something, do that).");
    }

    /**
     * Townstead called the player over for one of its stories (the line went to chat as Townstead sends it): into the
     * villager's conversation memory, as something it said, with why, so a reply in chat makes sense to it.
     */
    public static void calledOver(net.conczin.mca.entity.VillagerEntityMCA v, net.minecraft.server.level.ServerPlayer p, String text) {
        String t = Emotes.strip(text == null ? "" : text).replaceAll("§.", "").replaceAll("<[^>]*>", "").trim();
        if (t.isEmpty()) {
            return;
        }
        java.util.List<net.minecraft.util.Tuple<String, String>> mem = com.mcaaiexpansion.ChatMemory.memory()
                .computeIfAbsent(v.getUUID(), k -> new java.util.LinkedList<>());
        synchronized (mem) {
            if (!mem.isEmpty() && t.equals(mem.get(mem.size() - 1).getB())) {
                return; // already noted
            }
            mem.add(new net.minecraft.util.Tuple<>("user", "(Not a player message: you saw " + p.getScoreboardName()
                    + " nearby and called them over, because you have something of your own to talk over with them, a matter you have been"
                    + " meaning to raise. It is told when they open the Talk menu with you and pick it there; if they answer in chat,"
                    + " say you have something to ask and to come and talk properly.)"));
            mem.add(new net.minecraft.util.Tuple<>("assistant", t));
        }
    }

    /** Is this one of the scripted chatter lines other addons send on a timer (Townstead's dialogue.chat.*)? */
    public static boolean chatter(net.minecraft.network.chat.Component line) {
        if (!(line.getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents t)) {
            return false;
        }
        String k = t.getKey();
        while (k.startsWith("#")) {
            int dot = k.indexOf('.');
            if (dot < 0) {
                break;
            }
            k = k.substring(dot + 1);
        }
        return k.startsWith("dialogue.chat.");
    }

    private Concerns() {
    }
}
