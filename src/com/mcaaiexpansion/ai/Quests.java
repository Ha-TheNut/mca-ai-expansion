package com.mcaaiexpansion.ai;

import com.google.gson.Gson;
import com.mcaaiexpansion.Config;
import com.mcaaiexpansion.McaAiExpansion;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A villager asked "do you need anything?" can give the player a task of its own choosing, in its own words, and the
 * game checks it really gets done: bring something (counted as it is handed over), keep it company and safe for a while
 * (counted while the player stays close), deal with monsters (kills counted), or clear out a dangerous place it has
 * heard of (monsters killed there). Done = hearts, its thanks, and whatever reward it promised if it has it.
 */
public final class Quests {
    public static final class Quest {
        public String villager, villagerName, player, playerName;
        public String kind;            // fetch, protect, hunt, clear
        public String task;            // in the villager's words
        public String item = "", itemName = "";
        public String mob = "", mobName = "";
        public String place = "", dim = "";
        public int px, pz, count, got, minutes, reward;
        public long created, expires, near;
        public boolean done, paid, thanked;
    }

    private static final class Data {
        Map<String, Quest> quests = new HashMap<>();
        Map<String, Long> lastDone = new HashMap<>();
    }

    private static final long DAY = 24000;
    private static final int MAX_OPEN = 3, PROTECT_RANGE = 16, CLEAR_RANGE = 48, CLEAR_KILLS = 6, PLACE_RANGE = 1500, THANKS_RANGE = 32;
    private static final Map<String, Quest> QUESTS = new ConcurrentHashMap<>();
    private static final Map<String, Long> LAST_DONE = new ConcurrentHashMap<>();
    private static Path file;
    private static boolean dirty;

    public static boolean enabled() {
        return Config.get(Config.LIFE_QUESTS::get, true);
    }

    private static String key(VillagerEntityMCA v, ServerPlayer p) {
        return v.getUUID() + "/" + p.getUUID();
    }

    static Quest open(VillagerEntityMCA v, ServerPlayer p) {
        Quest q = QUESTS.get(key(v, p));
        return q == null || q.done ? null : q;
    }

    // ---- giving one (the give_quest tool) ----

    static String give(VillagerEntityMCA v, ServerPlayer p, String kind, String what, int count, int minutes, String place, String task) {
        if (!enabled()) {
            return "refused: you have nothing to ask of anyone";
        }
        load(p.server);
        long now = v.level().getGameTime();
        Quest have = QUESTS.get(key(v, p));
        if (have != null && !have.done) {
            return "refused: you already asked them: " + have.task + " (" + progress(have) + "). Remind them instead";
        }
        Long last = LAST_DONE.get(key(v, p));
        if (last != null && now - last < DAY) {
            return "refused: they already did something for you today; you have nothing more for them until tomorrow";
        }
        long theirs = QUESTS.values().stream().filter(q -> q.player.equals(p.getUUID().toString()) && !q.done).count();
        if (theirs >= MAX_OPEN) {
            return "refused: they already have their hands full with " + theirs + " tasks for other people";
        }
        String k = kind == null ? "" : kind.trim().toLowerCase(Locale.ROOT);
        if (Ages.child(v) && !k.equals("fetch")) {
            return "refused: you are a child: ask for something small instead, like a snack or something pretty";
        }
        String words = task == null ? "" : task.replaceAll("[\\p{Cntrl}\\[\\]]", " ").trim();
        if (words.isEmpty()) {
            return "refused: say what you want them to do (task)";
        }
        if (words.length() > 140) {
            words = words.substring(0, 140);
        }
        Quest q = new Quest();
        q.villager = v.getUUID().toString();
        q.villagerName = v.getName().getString();
        q.player = p.getUUID().toString();
        q.playerName = p.getScoreboardName();
        q.kind = k;
        q.task = words;
        q.created = now;
        q.near = 0;
        switch (k) {
            case "fetch" -> {
                if ("food".equals(ChatRouting.norm(what == null ? "" : what).trim())) {
                    q.item = "food";
                    q.itemName = "food";
                } else {
                    Item it = item(what);
                    if (it == null) {
                        return "refused: there is no such thing as " + what + "; name a real item (or food for anything to eat)";
                    }
                    q.item = BuiltInRegistries.ITEM.getKey(it).toString();
                    q.itemName = new ItemStack(it).getHoverName().getString();
                }
                q.count = Math.max(1, Math.min(64, count <= 0 ? 1 : count));
                q.reward = Math.min(8, 3 + q.count / 8);
                q.expires = now + 2 * DAY;
            }
            case "protect" -> {
                q.minutes = Math.max(2, Math.min(20, minutes <= 0 ? 5 : minutes));
                q.count = q.minutes;
                q.reward = Math.min(10, 2 + q.minutes / 2);
                q.expires = now + 2 * DAY;
            }
            case "hunt" -> {
                String m = ChatRouting.norm(what == null ? "" : what).trim();
                if (m.isEmpty() || m.startsWith("monster") || m.startsWith("any") || m.startsWith("hostile") || m.startsWith("mob")) {
                    q.mob = "monster";
                    q.mobName = "monsters";
                } else {
                    EntityType<?> t = mob(m);
                    if (t == null || t.getCategory() != MobCategory.MONSTER) {
                        return "refused: name a kind of monster (zombie, skeleton, spider...) or monsters";
                    }
                    q.mob = BuiltInRegistries.ENTITY_TYPE.getKey(t).toString();
                    q.mobName = t.getDescription().getString();
                }
                q.count = Math.max(1, Math.min(20, count <= 0 ? 5 : count));
                q.reward = Math.min(12, 3 + q.count / 2);
                q.expires = now + 2 * DAY;
            }
            case "clear" -> {
                Rumours.Place pl = place(v, place);
                if (pl == null) {
                    return "refused: you do not know of such a place; only a place from the list you know of";
                }
                q.place = Rumours.name(pl.id);
                q.dim = v.level().dimension().location().toString();
                q.px = pl.x;
                q.pz = pl.z;
                q.count = CLEAR_KILLS;
                q.reward = 15;
                q.expires = now + 5 * DAY;
            }
            default -> {
                return "refused: kind must be fetch, protect, hunt or clear";
            }
        }
        QUESTS.put(key(v, p), q);
        dirty = true;
        p.displayClientMessage(Component.translatable("mca_ai_expansion.quest.given", q.villagerName, q.task, goal(q)).withStyle(ChatFormatting.GOLD), false);
        McaAiExpansion.LOG.info("[quest] {} asked {}: {} ({}, {} hearts)", q.villagerName, q.playerName, q.task, goal(q), q.reward);
        return "they have your task: " + goal(q) + ". The game counts it; when it is done you will be told. Reward: they will feel your gratitude; "
                + "if you also promised them something, give it then";
    }

    /** They gave up, or the villager calls it off (end_quest). */
    static String end(VillagerEntityMCA v, ServerPlayer p) {
        Quest q = QUESTS.remove(key(v, p));
        if (q == null || q.done) {
            return "refused: you have not asked them for anything";
        }
        dirty = true;
        McaAiExpansion.LOG.info("[quest] {}: {} gave up \"{}\"", q.villagerName, q.playerName, q.task);
        return "the task is off: " + q.task;
    }

    // ---- progress ----

    /** The villager was handed something by this player (gift, throw, payment). */
    public static void received(VillagerEntityMCA v, UUID from, ItemStack stack, int count) {
        if (!enabled() || from == null || count <= 0) {
            return;
        }
        Quest q = QUESTS.get(v.getUUID() + "/" + from);
        if (q == null || q.done || !q.kind.equals("fetch")) {
            return;
        }
        boolean fits = q.item.equals("food") ? stack.getFoodProperties(v) != null : BuiltInRegistries.ITEM.getKey(stack.getItem()).toString().equals(q.item);
        if (!fits) {
            return;
        }
        q.got = Math.min(q.count, q.got + count);
        dirty = true;
        ServerPlayer p = v.getServer() == null ? null : v.getServer().getPlayerList().getPlayer(from);
        progressed(q, p, v);
    }

    /** A player killed something: monsters for hunts, and monsters at a place to clear. */
    public static void killed(LivingDeathEvent e) {
        if (!enabled() || !(e.getSource().getEntity() instanceof ServerPlayer p) || !(e.getEntity() instanceof Enemy) || QUESTS.isEmpty()) {
            return;
        }
        Entity dead = e.getEntity();
        String type = BuiltInRegistries.ENTITY_TYPE.getKey(dead.getType()).toString();
        String me = p.getUUID().toString();
        for (Quest q : QUESTS.values()) {
            if (q.done || !q.player.equals(me)) {
                continue;
            }
            boolean counts = q.kind.equals("hunt") && (q.mob.equals("monster") || q.mob.equals(type))
                    || q.kind.equals("clear") && dead.level().dimension().location().toString().equals(q.dim)
                    && Math.hypot(dead.getX() - q.px, dead.getZ() - q.pz) <= CLEAR_RANGE;
            if (counts) {
                q.got = Math.min(q.count, q.got + 1);
                dirty = true;
                VillagerEntityMCA v = villager(p.server, q);
                progressed(q, p, v);
            }
        }
    }

    /** Every 100 ticks per villager: time kept for protect tasks, rewards owed, tasks that ran out. */
    public static void tick(VillagerEntityMCA v) {
        if (!enabled() || QUESTS.isEmpty() || !(v.level() instanceof ServerLevel level)) {
            return;
        }
        String pre = v.getUUID() + "/";
        long now = level.getGameTime();
        for (Map.Entry<String, Quest> en : QUESTS.entrySet()) {
            if (!en.getKey().startsWith(pre)) {
                continue;
            }
            Quest q = en.getValue();
            ServerPlayer p = level.getServer().getPlayerList().getPlayer(UUID.fromString(q.player));
            if (q.done) {
                if (!q.paid && p != null) {
                    pay(q, v, p);
                }
                if (q.paid && q.thanked) {
                    QUESTS.remove(en.getKey());
                    dirty = true;
                }
                continue;
            }
            if (now > q.expires) {
                QUESTS.remove(en.getKey());
                dirty = true;
                McaAiExpansion.LOG.info("[quest] {}: \"{}\" for {} ran out", q.villagerName, q.task, q.playerName);
                continue;
            }
            if (q.kind.equals("protect") && p != null && p.level() == level && p.distanceTo(v) <= PROTECT_RANGE && v.isAlive()) {
                q.near += 100;
                dirty = true;
                if (q.near % 1200 == 0 || q.near >= q.minutes * 1200L) {
                    q.got = (int) Math.min(q.count, q.near / 1200);
                    progressed(q, p, v); // once a minute: shows progress, or finishes it
                }
            }
        }
    }

    private static void progressed(Quest q, ServerPlayer p, VillagerEntityMCA v) {
        if (q.got < Math.max(1, q.count)) {
            if (p != null) {
                p.displayClientMessage(Component.translatable("mca_ai_expansion.quest.progress", q.villagerName, progress(q)).withStyle(ChatFormatting.YELLOW), true);
            }
            return;
        }
        q.done = true;
        dirty = true;
        long now = v != null ? v.level().getGameTime() : p != null ? p.level().getGameTime() : 0;
        LAST_DONE.put(q.villager + "/" + q.player, now);
        McaAiExpansion.LOG.info("[quest] {} did {}'s task: {}", q.playerName, q.villagerName, q.task);
        if (v != null) {
            Diary.add(v, q.playerName + " did the task you gave them: " + q.task);
        }
        if (p != null) {
            p.displayClientMessage(Component.translatable("mca_ai_expansion.quest.done", q.villagerName, q.task).withStyle(ChatFormatting.GOLD), false);
        }
        if (v != null && p != null) {
            pay(q, v, p);
        }
    }

    /** Hearts, and its thanks if they are near (otherwise it thanks them the next time they talk). */
    private static void pay(Quest q, VillagerEntityMCA v, ServerPlayer p) {
        if (q.paid) {
            return;
        }
        q.paid = true;
        dirty = true;
        v.getVillagerBrain().getMemoriesForPlayer(p).modHearts(q.reward);
        Feelings.book(v, p, q.reward); // past the daily limit, but it counts: talk and gifts stop sooner today
        v.getVillagerBrain().modifyMoodValue(Math.min(10, q.reward));
        if (v.level() instanceof ServerLevel level) {
            level.broadcastEntityEvent(v, (byte) 16);
        }
        Loyalty.talk(v, p, Math.min(5, q.reward / 3), "help");
        McaAiExpansion.LOG.info("[quest] {} -> {}: +{} hearts for \"{}\"", q.villagerName, q.playerName, q.reward, q.task);
        if (p.level() == v.level() && p.distanceTo(v) <= THANKS_RANGE && !Ages.babbles(v)) {
            q.thanked = true;
            Brain.event(p, v, p.getScoreboardName() + " has done what you asked of them: " + q.task + " (" + goal(q) + "). Thank them in your own way, warmly; "
                    + "if you promised them a reward and have it, give it now with give_item");
        }
    }

    // ---- what the villager is told ----

    /** For the chat prompt (server thread): its open task for them, thanks it owes, and how to give one when asked. */
    static String prompt(VillagerEntityMCA v, ServerPlayer p, java.util.Set<String> tools) {
        if (!enabled()) {
            return "";
        }
        load(p.server);
        StringBuilder sb = new StringBuilder();
        Quest q = QUESTS.get(key(v, p));
        if (q != null && q.done && !q.thanked) {
            q.thanked = true;
            dirty = true;
            sb.append(Prompts.t("quest.done", "They did what you asked of them: {task}. Thank them warmly now, and give any reward you promised if you have it.", "task", q.task)).append('\n');
        } else if (q != null && !q.done) {
            sb.append(Prompts.t("quest.open", "You asked them: {task} ({goal}; so far {progress}). It is not done yet.", "task", q.task, "goal", goal(q), "progress", progress(q))).append('\n');
        }
        if (tools.contains("give_quest")) {
            sb.append(Prompts.t("quest.give", "- If they ask whether you need or want anything, or offer help, you can give them a task with give_quest: something you really need or want, " + "fitting you, your job, your home and what is going on: food or materials you are short of (fetch), keeping you safe a while (protect), " + "monsters that trouble you or the village (hunt), or, if you know of a dangerous place, clearing it out (clear). Small for strangers, bigger " + "for people you trust. Say it in your own words; you may promise a small reward you really have. Or say you need nothing, if so."));
            List<Rumours.Place> places = places(v);
            if (!places.isEmpty()) {
                sb.append(Prompts.t("quest.places", " Places you know of that could be cleared: "));
                for (int i = 0; i < Math.min(5, places.size()); i++) {
                    Rumours.Place pl = places.get(i);
                    sb.append(i + 1).append(") ").append(Rumours.name(pl.id)).append(i + 1 < Math.min(5, places.size()) ? "; " : ".");
                }
            }
            sb.append("\n");
        }
        return sb.toString();
    }

    private static String goal(Quest q) {
        return switch (q.kind) {
            case "fetch" -> "bring " + q.count + " " + q.itemName;
            case "protect" -> "stay close and keep them safe for " + q.minutes + " minutes";
            case "hunt" -> "kill " + q.count + " " + q.mobName;
            case "clear" -> "clear out the " + q.place + " (kill " + q.count + " monsters there)";
            default -> q.task;
        };
    }

    private static String progress(Quest q) {
        return q.kind.equals("protect") ? q.got + " of " + q.minutes + " minutes" : q.got + " of " + q.count;
    }

    // ---- lookups ----

    static Item item(String name) {
        String q = ChatRouting.norm(name == null ? "" : name).trim();
        if (q.isEmpty()) {
            return null;
        }
        String one = Tools.singular(q);
        Item contains = null;
        for (Item it : BuiltInRegistries.ITEM) {
            ResourceLocation id = BuiltInRegistries.ITEM.getKey(it);
            String path = id.getPath().replace('_', ' ');
            String shown = ChatRouting.norm(new ItemStack(it).getHoverName().getString());
            if (path.equals(q) || path.equals(one) || shown.equals(q) || shown.equals(one)) {
                return it;
            }
            if (contains == null && id.getNamespace().equals("minecraft") && (path.endsWith(" " + one) || shown.endsWith(" " + one))) {
                contains = it;
            }
        }
        return contains;
    }

    private static EntityType<?> mob(String name) {
        String one = Tools.singular(name);
        for (EntityType<?> t : BuiltInRegistries.ENTITY_TYPE) {
            String path = BuiltInRegistries.ENTITY_TYPE.getKey(t).getPath().replace('_', ' ');
            String shown = ChatRouting.norm(t.getDescription().getString());
            if (path.equals(name) || path.equals(one) || shown.equals(name) || shown.equals(one)) {
                return t;
            }
        }
        return null;
    }

    private static List<Rumours.Place> places(VillagerEntityMCA v) {
        List<Rumours.Place> out = new ArrayList<>();
        for (Rumours.Place pl : Rumours.placesFor(v)) {
            if (Math.hypot(pl.x - v.getX(), pl.z - v.getZ()) <= PLACE_RANGE) {
                out.add(pl);
            }
        }
        return out;
    }

    private static Rumours.Place place(VillagerEntityMCA v, String which) {
        List<Rumours.Place> list = places(v);
        String w = ChatRouting.norm(which == null ? "" : which).trim();
        if (list.isEmpty() || w.isEmpty()) {
            return null;
        }
        try {
            int n = Integer.parseInt(w.replaceAll("[^0-9]", ""));
            if (n >= 1 && n <= list.size()) {
                return list.get(n - 1);
            }
        } catch (NumberFormatException ignored) {
            // a name
        }
        for (Rumours.Place pl : list) {
            String name = ChatRouting.norm(Rumours.name(pl.id));
            if (name.contains(w) || w.contains(name)) {
                return pl;
            }
        }
        return null;
    }

    private static VillagerEntityMCA villager(MinecraftServer server, Quest q) {
        UUID id = UUID.fromString(q.villager);
        for (ServerLevel l : server.getAllLevels()) {
            if (l.getEntity(id) instanceof VillagerEntityMCA v) {
                return v;
            }
        }
        return null;
    }

    // ---- saving ----

    public static synchronized void load(MinecraftServer server) {
        if (file != null) {
            return;
        }
        file = server.getWorldPath(LevelResource.ROOT).resolve("data").resolve("mca_ai_expansion_quests.json");
        if (!Files.exists(file)) {
            return;
        }
        try {
            Data d = new Gson().fromJson(Files.readString(file, StandardCharsets.UTF_8), Data.class);
            if (d != null) {
                if (d.quests != null) {
                    QUESTS.putAll(d.quests);
                }
                if (d.lastDone != null) {
                    LAST_DONE.putAll(d.lastDone);
                }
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
        Data d = new Data();
        d.quests = new HashMap<>(QUESTS);
        d.lastDone = new HashMap<>(LAST_DONE);
        com.mcaaiexpansion.Persist.write(file, new Gson().toJson(d));
    }

    public static Set<UUID> ids() {
        Set<UUID> out = new HashSet<>();
        QUESTS.values().forEach(q -> out.add(UUID.fromString(q.villager)));
        return out;
    }

    public static void forgetVillager(UUID id) {
        String pre = id + "/";
        if (QUESTS.keySet().removeIf(k -> k.startsWith(pre)) | LAST_DONE.keySet().removeIf(k -> k.startsWith(pre))) {
            dirty = true;
        }
    }

    public static synchronized void reset() {
        QUESTS.clear();
        LAST_DONE.clear();
        file = null;
        dirty = false;
    }

    private Quests() {
    }
}
