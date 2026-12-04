package com.mcaaiexpansion.ai;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import com.mcaaiexpansion.McaAiExpansion;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.LevelResource;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * What villagers were given as gifts. A gift is the villager's own: giving it away again (even back to the giver)
 * needs policy.giftBackHearts. Saved to world/data/mca_ai_expansion_gifts.json.
 */
public final class Gifts {
    public static final class Gift {
        public String item;      // registry id
        public String name;      // display name
        public int count;
        public String from;      // giver UUID
        public String fromName;
        public int value;        // hearts the gift earned when given = how much the villager valued it
    }

    private static final Map<UUID, List<Gift>> GIFTS = new ConcurrentHashMap<>();
    private static Path file;

    /** The villager MCA is handing a gift to right now (server thread): MCA's scripted thanks are dropped for the AI's own. */
    public static final ThreadLocal<UUID> REACTING = new ThreadLocal<>();

    public static boolean reacting(UUID villager) {
        return villager != null && villager.equals(REACTING.get());
    }

    /** The villager reacts to what it was handed, in its own words (instead of MCA's scripted thanks). */
    public static void react(VillagerEntityMCA v, net.minecraft.server.level.ServerPlayer p, ItemStack gift, int got, String kind, int value) {
        if (!Brain.ready()) {
            return;
        }
        String who = p.getScoreboardName(), what = (got > 1 ? got + " " : "") + gift.getHoverName().getString();
        String note = AddonItems.note(gift);
        String item = what + (note.isEmpty() ? "" : " (" + note + ")");
        String event = switch (kind) {
            case "refused" -> who + " just tried to give you " + item + ", but you did not take it. Say so briefly in your own words, true to how you feel about them.";
            case "deal" -> who + " just handed you " + item + " for the matter you have with them (not a gift). Acknowledge it briefly in your own words.";
            default -> {
                String liking = value >= 10 ? "love" : value >= 4 ? "really like" : value > 0 ? "like" : value == 0 ? "do not care much for" : "dislike";
                yield who + " just gave you " + item + " as a gift. You " + liking + " it. React now in your own words, briefly, in character and true to how "
                        + "you feel about " + who + " right now: a gift does not wipe out anger or distrust (you may stay cold, grudging or suspicious); "
                        + "if you like them, show it.";
            }
        };
        Brain.event(p, v, event);
    }

    public static void record(VillagerEntityMCA v, ItemStack stack, int count, UUID from, String fromName, int value) {
        Gift g = new Gift();
        g.item = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
        g.name = stack.getHoverName().getString();
        g.count = count;
        g.from = from.toString();
        g.fromName = fromName;
        g.value = Math.max(0, value);
        GIFTS.computeIfAbsent(v.getUUID(), k -> new CopyOnWriteArrayList<>()).add(g);
        String note = AddonItems.note(stack); // what another addon's item means (a royal pardon, a love letter...)
        Diary.add(v, fromName + " gave you " + (count > 1 ? count + " " : "") + g.name + (note.isEmpty() ? "" : " (" + note + ")"));
        save(v.getServer());
    }

    /** How many of this item the villager holds as gifts. */
    public static int gifted(VillagerEntityMCA v, ItemStack like) {
        String id = BuiltInRegistries.ITEM.getKey(like.getItem()).toString();
        int n = 0;
        for (Gift g : GIFTS.getOrDefault(v.getUUID(), List.of())) {
            if (g.item.equals(id)) {
                n += g.count;
            }
        }
        return n;
    }

    /** Highest value among the gifts of this item (0 if none). */
    public static int value(VillagerEntityMCA v, ItemStack like) {
        String id = BuiltInRegistries.ITEM.getKey(like.getItem()).toString();
        int best = 0;
        for (Gift g : GIFTS.getOrDefault(v.getUUID(), List.of())) {
            if (g.item.equals(id)) {
                best = Math.max(best, g.value);
            }
        }
        return best;
    }

    /** Hearts needed to give this gifted item away again: it depends on how much it was valued (and greed). */
    public static int heartsToGiveBack(VillagerEntityMCA v, ItemStack like) {
        int base = com.mcaaiexpansion.Config.get(com.mcaaiexpansion.Config.POLICY_GIFT_BACK_HEARTS::get, 10);
        int per = com.mcaaiexpansion.Config.get(com.mcaaiexpansion.Config.POLICY_GIFT_BACK_PER_VALUE::get, 5);
        int need = base + per * value(v, like) + ("greedy".equals(Relations.personality(v)) ? 20 : 0);
        return Math.min(100, need);
    }

    /** First giver of this item, for wording. */
    public static String giver(VillagerEntityMCA v, ItemStack like) {
        String id = BuiltInRegistries.ITEM.getKey(like.getItem()).toString();
        for (Gift g : GIFTS.getOrDefault(v.getUUID(), List.of())) {
            if (g.item.equals(id)) {
                return g.fromName;
            }
        }
        return null;
    }

    /** The villager no longer has some of these (gave them away, used them up): drop that many from the record. */
    public static void used(VillagerEntityMCA v, ItemStack like, int count) {
        List<Gift> list = GIFTS.get(v.getUUID());
        if (list == null) {
            return;
        }
        String id = BuiltInRegistries.ITEM.getKey(like.getItem()).toString();
        for (Gift g : list) {
            if (count <= 0) {
                break;
            }
            if (g.item.equals(id)) {
                int take = Math.min(count, g.count);
                g.count -= take;
                count -= take;
            }
        }
        list.removeIf(g -> g.count <= 0);
        save(v.getServer());
    }

    /** For the prompt: only who gave it gifts (the list is in check_self). */
    public static String summary(VillagerEntityMCA v) {
        List<Gift> list = GIFTS.getOrDefault(v.getUUID(), List.of());
        if (list.isEmpty()) {
            return "";
        }
        Map<String, Integer> by = new java.util.LinkedHashMap<>();
        for (Gift g : list) {
            by.merge(g.fromName, 1, Integer::sum);
        }
        List<String> parts = new ArrayList<>();
        by.forEach((k, n) -> parts.add(k + " (" + n + ")"));
        return "Gifts you have been given, yours now (check_self lists them): from " + String.join(", ", parts) + ".";
    }

    public static String describe(VillagerEntityMCA v) {
        List<Gift> list = GIFTS.getOrDefault(v.getUUID(), List.of());
        if (list.isEmpty()) {
            return "";
        }
        List<String> parts = new ArrayList<>();
        for (Gift g : list) {
            String how = g.value >= 12 ? ", you treasure it" : g.value >= 6 ? ", you value it" : g.value >= 2 ? ", nice to have" : ", not worth much to you";
            parts.add(g.count + " " + g.name + " (from " + g.fromName + how + ")");
        }
        return "Gifts you were given, which are your own now: " + String.join(", ", parts) + ".";
    }

    public static synchronized void load(MinecraftServer server) {
        if (file != null) {
            return;
        }
        file = server.getWorldPath(LevelResource.ROOT).resolve("data").resolve("mca_ai_expansion_gifts.json");
        if (!Files.exists(file)) {
            return;
        }
        try {
            Map<String, List<Gift>> data = new Gson().fromJson(Files.readString(file, StandardCharsets.UTF_8),
                    new TypeToken<Map<String, List<Gift>>>() { }.getType());
            data.forEach((k, v) -> GIFTS.put(UUID.fromString(k), new CopyOnWriteArrayList<>(v)));
        } catch (Exception ex) {
            McaAiExpansion.LOG.warn("Could not read {}", file, ex);
        }
    }

    private static volatile boolean dirty;

    /** Mark as changed; written within 30 s (and on shutdown) by flush(). */
    static void save(MinecraftServer server) {
        dirty = true;
    }

    public static void markDirty() {
        dirty = true;
    }

    public static void flush(MinecraftServer server) {
        if (dirty) {
            dirty = false;
            writeNow(server);
        }
    }

    /** A villager died: drop what belonged to it. */
    /** Villagers this store remembers (for clearing out the dead). */
    public static java.util.Set<UUID> ids() {
        return new java.util.HashSet<>(GIFTS.keySet());
    }

    public static void forgetVillager(java.util.UUID id) {
        if (GIFTS.remove(id) != null) {
            dirty = true;
        }
    }

    /** World closed: forget everything so the next world starts clean. */
    public static synchronized void reset() {
        GIFTS.clear();
        file = null;
        dirty = false;
    }

    static synchronized void writeNow(MinecraftServer server) {
        if (server == null) {
            return;
        }
        load(server);
        try {
            Map<String, List<Gift>> data = new HashMap<>();
            GIFTS.forEach((k, v) -> {
                if (!v.isEmpty()) {
                    data.put(k.toString(), new ArrayList<>(v));
                }
            });
            com.mcaaiexpansion.Persist.write(file, new Gson().toJson(data));
        } catch (Exception ex) {
            McaAiExpansion.LOG.warn("Could not save gifts", ex);
        }
    }

    private Gifts() {
    }
}
