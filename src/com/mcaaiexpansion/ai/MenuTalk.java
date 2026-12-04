package com.mcaaiexpansion.ai;

import com.mcaaiexpansion.Config;
import com.mcaaiexpansion.McaAiExpansion;
import com.mcaaiexpansion.net.TalkPayloads;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Tuple;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Talking to a villager in MCA's menu. The Talk button opens the conversation (the same memory as chat, shown as this
 * player's part of it), the player types under the line, and the villager answers in the menu instead of game chat.
 * A fresh conversation starts with the villager greeting them in its own words.
 */
public final class MenuTalk {
    private static final double RANGE = 12.0;
    private static final long FRESH_TICKS = 12000; // 10 minutes without talking = a new conversation, greeted

    /** player -> villager they have the talk menu open with */
    private static final Map<UUID, UUID> OPEN = new ConcurrentHashMap<>();
    /** players waiting for an answer (one at a time) */
    private static final Set<UUID> BUSY = ConcurrentHashMap.newKeySet();
    /** villager/player -> game time they last talked */
    private static final Map<String, Long> LAST = new ConcurrentHashMap<>();

    private static final java.util.concurrent.ThreadPoolExecutor WORK = new java.util.concurrent.ThreadPoolExecutor(1, 4, 30,
            java.util.concurrent.TimeUnit.SECONDS, new java.util.concurrent.ArrayBlockingQueue<>(32), r -> {
        Thread t = new Thread(r, "MCA AI Expansion menu talk");
        t.setDaemon(true);
        return t;
    }, new java.util.concurrent.ThreadPoolExecutor.DiscardOldestPolicy());

    public static boolean enabled() {
        return Config.get(Config.BRAIN_ENABLED::get, true) && Config.get(Config.CHAT_MENU_TALK::get, true) && Brain.ready();
    }

    /** Is this player talking with this villager in the menu right now? */
    public static boolean talking(ServerPlayer p, VillagerEntityMCA v) {
        return v.getUUID().equals(OPEN.get(p.getUUID()));
    }

    // ---- from the client (server thread) ----

    public static void open(ServerPlayer p, UUID id) {
        VillagerEntityMCA v = villager(p, id);
        if (v == null) {
            return;
        }
        if (!enabled()) {
            send(p, v, false, List.of(), false);
            return;
        }
        OPEN.put(p.getUUID(), v.getUUID());
        long now = v.level().getGameTime();
        // stand still facing the player while the talk is open (MCA does not always hold a villager for its menu)
        Attention.start(v.getUUID(), p.getUUID(), now + 20L * 60 * 10);
        Long last = LAST.get(key(p, v));
        boolean fresh = last == null || now - last > FRESH_TICKS;
        boolean greet = fresh && Config.get(Config.CHAT_MENU_GREETING::get, true) && !BUSY.contains(p.getUUID());
        send(p, v, greet, history(p, v), true);
        if (greet) {
            BUSY.add(p.getUUID());
            LAST.put(key(p, v), now);
            WORK.execute(() -> {
                try {
                    Brain.greet(p, v);
                } catch (Throwable t) {
                    McaAiExpansion.LOG.warn("Villager greeting failed", t);
                } finally {
                    BUSY.remove(p.getUUID());
                    p.server.execute(() -> refresh(p, v));
                }
            });
        }
    }

    public static void say(ServerPlayer p, UUID id, String raw) {
        VillagerEntityMCA v = villager(p, id);
        String text = raw == null ? "" : raw.replaceAll("[\\p{Cntrl}]", " ").trim();
        if (v == null && enabled() && p.serverLevel().getEntity(id) instanceof VillagerEntityMCA far && far.isAlive()) {
            // too far away to hear: say so (the talk is not left waiting for an answer that never comes)
            List<String> lines = history(p, far);
            lines.add("e|" + far.getName().getString() + " is too far away to hear you.");
            send(p, far, false, lines, true);
            return;
        }
        if (v == null || text.isEmpty() || !enabled()) {
            return;
        }
        if (text.length() > TalkPayloads.MAX_TEXT) {
            text = text.substring(0, TalkPayloads.MAX_TEXT);
        }
        if (!BUSY.add(p.getUUID())) {
            return; // still answering the last one
        }
        OPEN.put(p.getUUID(), v.getUUID());
        LAST.put(key(p, v), v.level().getGameTime());
        McaAiExpansion.LOG.info("[villager talk, menu] <{}> to {}: {}", p.getScoreboardName(), v.getName().getString(), text);
        List<String> shown = history(p, v);
        shown.add("y|" + text); // shown at once, while the villager thinks
        send(p, v, true, shown, true);
        String msg = text;
        WORK.execute(() -> {
            try {
                Optional<String> r = Brain.answerInMenu(p, v, msg);
                if (r.isEmpty()) {
                    McaAiExpansion.LOG.info("[villager talk, menu] {} gave no answer", v.getName().getString());
                }
            } catch (Throwable t) {
                McaAiExpansion.LOG.warn("Menu talk failed", t);
            } finally {
                BUSY.remove(p.getUUID());
                p.server.execute(() -> refresh(p, v));
            }
        });
    }

    /** It just spoke to them first: opening the menu now carries on that conversation, with no second hello. */
    public static void spoke(ServerPlayer p, VillagerEntityMCA v) {
        LAST.put(key(p, v), v.level().getGameTime());
    }

    public static void close(ServerPlayer p) {
        UUID v = OPEN.remove(p.getUUID());
        if (v != null) {
            Attention.Entry a = Attention.get(v);
            if (a != null && a.player().equals(p.getUUID())) {
                Attention.stop(v); // back to what they were doing
            }
        }
    }

    /** Send the conversation again (after an answer, or when something happened while the menu is open). */
    public static void refresh(ServerPlayer p, VillagerEntityMCA v) {
        if (talking(p, v) && !p.hasDisconnected()) {
            send(p, v, BUSY.contains(p.getUUID()), history(p, v), true);
        }
    }

    // ---- helpers ----

    private static VillagerEntityMCA villager(ServerPlayer p, UUID id) {
        if (p.serverLevel().getEntity(id) instanceof VillagerEntityMCA v && v.isAlive() && v.distanceTo(p) <= RANGE) {
            return v;
        }
        return null;
    }

    private static void send(ServerPlayer p, VillagerEntityMCA v, boolean thinking, List<String> lines, boolean enabled) {
        com.mcaaiexpansion.Platform.sendToPlayer(p, new TalkPayloads.History(v.getUUID(), enabled, thinking, lines));
    }

    private static String key(ServerPlayer p, VillagerEntityMCA v) {
        return v.getUUID() + "/" + p.getUUID();
    }

    /**
     * This player's part of the villager's conversation memory (chat and menu alike): their lines, the villager's answers
     * to them, and things they did (gifts). Other players' talk with the villager stays private.
     */
    static List<String> history(ServerPlayer p, VillagerEntityMCA v) {
        List<String> out = historyLines(p, v);
        Offers.Offer o = Offers.open(p, v);
        if (o != null) {
            out.add(Offers.line(o, v));
        }
        return out;
    }

    private static List<String> historyLines(ServerPlayer p, VillagerEntityMCA v) {
        List<Tuple<String, String>> mem = com.mcaaiexpansion.ChatMemory.memory().get(v.getUUID());
        List<String> out = new ArrayList<>();
        if (mem == null) {
            return out;
        }
        List<Tuple<String, String>> copy;
        synchronized (mem) {
            copy = List.copyOf(mem);
        }
        String name = p.getScoreboardName();
        boolean mine = false;
        boolean notes = com.mcaaiexpansion.Config.get(com.mcaaiexpansion.Config.CHAT_SHOW_ACTION_NOTES::get, false);
        for (Tuple<String, String> t : copy) {
            String s = t.getB() == null ? "" : t.getB().trim();
            if ("user".equals(t.getA())) {
                mine = false;
                if (s.startsWith(name + ":")) {
                    mine = true;
                    out.add("y|" + s.substring(name.length() + 1).trim());
                } else if (s.startsWith(name + " (to all of you):")) {
                    mine = true;
                    out.add("y|" + s.substring(name.length() + 17).trim());
                } else if (s.startsWith("(Not a player message:") || s.startsWith("(Greeting:")) {
                    mine = s.contains(name); // a greeting or an event about this player: only the answer shows
                } else if (s.startsWith("(") && s.contains(name)) {
                    mine = true;
                    if (notes || s.startsWith("(" + name + " gave you ") && s.endsWith(" as a gift.)")) { // the rest are notes for the AI
                        out.add("e|" + s.replace(name + " gave you ", "You gave " + v.getName().getString() + " ")
                                .replace(name + " ", "You ").replaceAll("^\\(|\\)$", ""));
                    }
                }
            } else if (mine) {
                String r = notes ? s : Brain.stripActions(s);
                if (!notes && r.startsWith("(") && r.endsWith(")")) {
                    r = ""; // "(Done.)" and the like: notes for the AI, not something it said
                }
                if (!r.isEmpty()) {
                    out.add("v|" + r);
                }
            }
        }
        return out;
    }

    public static void forgetPlayer(UUID player) {
        OPEN.remove(player);
        BUSY.remove(player);
    }

    public static void reset() {
        OPEN.clear();
        BUSY.clear();
        LAST.clear();
    }

    private MenuTalk() {
    }
}
