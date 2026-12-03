package com.mcaaiexpansion.ai;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import com.mcaaiexpansion.Config;
import com.mcaaiexpansion.McaAiExpansion;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.ai.MoveState;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.AABB;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Standing orders. The brain writes small rules for a villager ("when something attacks Master_Nut, attack it");
 * the game checks them itself (no AI request), instantly. A rule can also wake the brain up to think about what
 * happened. Saved to world/data/mca_ai_expansion_rules.json.
 */
public final class Rules {
    public static final Set<String> TRIGGERS = Set.of("player_attacked", "mob_targets_player", "i_am_attacked", "hostile_near_me",
            "hostile_near_player", "player_far", "my_health_low", "night_falls", "day_breaks", "every_seconds", "after_seconds");
    public static final Set<String> ACTIONS = Set.of("attack", "flee", "follow", "stay", "move_freely", "go_home", "draw_weapon",
            "put_away_weapon", "say", "think");

    public static final class Rule {
        public String id;
        public String when;
        public String filter = "hostile";
        public double value;
        public String player;      // UUID of the player the rule is about
        public String playerName;
        public String owner;       // UUID of the player who set it
        public String ownerName;
        public String action;
        public String text = "";
        public int minHearts = Integer.MIN_VALUE;
        public boolean onlyIfArmed;
        public boolean once;
        public long expires;       // epoch millis, 0 = never
        public long lastFired;     // game time
        public long created;       // game time
        public String note = "";

        String describe() {
            StringBuilder sb = new StringBuilder(id + ": when " + when.replace('_', ' '));
            if (playerName != null && !playerName.isEmpty() && when.contains("player")) {
                sb.append(" (").append(playerName).append(")");
            }
            if (!filter.isEmpty() && (when.contains("attack") || when.contains("hostile") || when.contains("mob"))) {
                sb.append(" [").append(filter).append("]");
            }
            if (value > 0) {
                sb.append(" ").append((int) value);
            }
            sb.append(" -> ").append(action);
            if (!text.isEmpty()) {
                sb.append(" \"").append(text).append("\"");
            }
            if (onlyIfArmed) {
                sb.append(", only if armed");
            }
            if (once) {
                sb.append(", once");
            }
            if (ownerName != null) {
                sb.append(" (set for ").append(ownerName).append(")");
            }
            return sb.toString();
        }
    }

    private static final Map<UUID, List<Rule>> RULES = new ConcurrentHashMap<>();
    private static final Map<UUID, Long> LAST_WAKE = new ConcurrentHashMap<>();
    private static final Map<UUID, Boolean> WAS_NIGHT = new ConcurrentHashMap<>();
    private static Path file;
    private static int nextId = 1;

    // ---- store ----

    public static List<Rule> of(UUID villager) {
        return RULES.getOrDefault(villager, List.of());
    }

    public static String add(VillagerEntityMCA v, Rule r) {
        List<Rule> list = RULES.computeIfAbsent(v.getUUID(), k -> new CopyOnWriteArrayList<>());
        int max = Config.get(Config.RULES_MAX_PER_VILLAGER::get, 8);
        if (list.size() >= max) {
            return "refused: you already have " + max + " standing orders; remove one first";
        }
        r.id = "r" + (nextId++);
        r.created = v.level().getGameTime();
        list.add(r);
        save(v.getServer());
        return "standing order " + r.id + " set: " + r.describe();
    }

    /** Remove orders: only the asker's own, unless they lead the villager's village. */
    public static String remove(VillagerEntityMCA v, ServerPlayer asker, String id) {
        List<Rule> list = RULES.get(v.getUUID());
        if (list == null || list.isEmpty()) {
            return "you have no standing orders";
        }
        int before = list.size();
        boolean all = id == null || id.isBlank() || id.equalsIgnoreCase("all");
        int[] notTheirs = {0};
        list.removeIf(r -> {
            if (!all && !r.id.equalsIgnoreCase(id.trim())) {
                return false;
            }
            if (!Policy.manages(v, asker, r.owner)) {
                notTheirs[0]++;
                return false;
            }
            return true;
        });
        int removed = before - list.size();
        save(v.getServer());
        String msg = removed == 0 ? (all ? "none of your orders were from " + asker.getScoreboardName() : "no standing order " + id + " from " + asker.getScoreboardName())
                : "removed " + removed + " standing order" + (removed == 1 ? "" : "s");
        return msg + (notTheirs[0] > 0 ? "; " + notTheirs[0] + " order(s) from other people stay (only they or a village leader can remove them)" : "");
    }

    /** Remove the orders a player gave this villager (when they send it off). Returns how many. */
    public static int removeFrom(VillagerEntityMCA v, ServerPlayer owner) {
        List<Rule> list = RULES.get(v.getUUID());
        if (list == null || list.isEmpty()) {
            return 0;
        }
        int before = list.size();
        list.removeIf(r -> owner.getUUID().toString().equals(r.owner));
        int n = before - list.size();
        if (n > 0) {
            save(v.getServer());
        }
        return n;
    }

    public static String list(VillagerEntityMCA v) {
        List<Rule> list = of(v.getUUID());
        if (list.isEmpty()) {
            return "You have no standing orders.";
        }
        List<String> parts = new ArrayList<>();
        for (Rule r : list) {
            parts.add(r.describe());
        }
        return "Your standing orders: " + String.join("; ", parts) + ".";
    }

    public static synchronized void load(MinecraftServer server) {
        if (file != null) {
            return;
        }
        file = server.getWorldPath(LevelResource.ROOT).resolve("data").resolve("mca_ai_expansion_rules.json");
        if (!Files.exists(file)) {
            return;
        }
        try {
            Map<String, List<Rule>> data = new Gson().fromJson(Files.readString(file, StandardCharsets.UTF_8),
                    new TypeToken<Map<String, List<Rule>>>() { }.getType());
            int n = 0;
            for (Map.Entry<String, List<Rule>> e : data.entrySet()) {
                RULES.put(UUID.fromString(e.getKey()), new CopyOnWriteArrayList<>(e.getValue()));
                for (Rule r : e.getValue()) {
                    n++;
                    try {
                        nextId = Math.max(nextId, Integer.parseInt(r.id.substring(1)) + 1);
                    } catch (Exception ignored) {
                        // odd id
                    }
                }
            }
            McaAiExpansion.LOG.info("Loaded {} standing orders", n);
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
        return new java.util.HashSet<>(RULES.keySet());
    }

    public static void forgetVillager(java.util.UUID id) {
        if (RULES.remove(id) != null) {
            dirty = true;
        }
        LAST_WAKE.remove(id);
        WAS_NIGHT.remove(id);
    }

    /** World closed: forget everything so the next world starts clean. */
    public static synchronized void reset() {
        RULES.clear();
        LAST_WAKE.clear();
        WAS_NIGHT.clear();
        nextId = 1;
        file = null;
        dirty = false;
    }

    static synchronized void writeNow(MinecraftServer server) {
        if (server == null) {
            return;
        }
        load(server);
        try {
            Map<String, List<Rule>> data = new java.util.HashMap<>();
            RULES.forEach((k, v) -> {
                if (!v.isEmpty()) {
                    data.put(k.toString(), new ArrayList<>(v));
                }
            });
            com.mcaaiexpansion.Persist.write(file, new GsonBuilder().create().toJson(data));
        } catch (Exception ex) {
            McaAiExpansion.LOG.warn("Could not save standing orders", ex);
        }
    }

    // ---- evaluation ----

    /** Every 10 ticks per villager with rules (server thread). */
    public static void tick(VillagerEntityMCA v) {
        List<Rule> list = RULES.get(v.getUUID());
        if (list == null || list.isEmpty() || !Config.get(Config.RULES_ENABLED::get, true)) {
            return;
        }
        ServerLevel level = (ServerLevel) v.level();
        long now = level.getGameTime();
        long wall = System.currentTimeMillis();
        boolean night = level.isNight();
        Boolean wasNight = WAS_NIGHT.put(v.getUUID(), night);
        boolean changed = false;
        for (Rule r : list) {
            if (r.expires > 0 && wall > r.expires) {
                list.remove(r);
                changed = true;
                continue;
            }
            ServerPlayer p = player(level, r.player);
            switch (r.when) {
                case "mob_targets_player" -> {
                    if (p != null && p.level() == level && p.distanceTo(v) < 32) {
                        for (Mob m : level.getEntitiesOfClass(Mob.class, new AABB(p.blockPosition()).inflate(24), m -> m.getTarget() == p)) {
                            if (matches(r, m)) {
                                changed |= fire(v, r, p, m);
                                break;
                            }
                        }
                    }
                }
                case "hostile_near_me", "hostile_near_player" -> {
                    Entity centre = r.when.equals("hostile_near_me") ? v : p != null && p.level() == level ? p : null;
                    double radius = r.value > 0 ? Math.min(r.value, 32) : 12;
                    if (centre != null && centre.distanceTo(v) < 48) {
                        for (Entity e : level.getEntities(v, new AABB(centre.blockPosition()).inflate(radius),
                                e -> e instanceof LivingEntity le && le.isAlive() && e != centre)) {
                            if (e.distanceTo(centre) <= radius && matches(r, e)
                                    && (v.hasLineOfSight(e) || centre instanceof LivingEntity c && c.hasLineOfSight(e))) {
                                changed |= fire(v, r, p, e);
                                break;
                            }
                        }
                    }
                }
                case "player_far" -> {
                    if (p != null && p.level() == level && p.distanceTo(v) > (r.value > 0 ? r.value : 16)) {
                        changed |= fire(v, r, p, p);
                    }
                }
                case "my_health_low" -> {
                    if (v.getHealth() / v.getMaxHealth() * 100 <= (r.value > 0 ? r.value : 40)) {
                        changed |= fire(v, r, p, null);
                    }
                }
                case "night_falls" -> {
                    if (night && Boolean.FALSE.equals(wasNight)) {
                        changed |= fire(v, r, p, null);
                    }
                }
                case "day_breaks" -> {
                    if (!night && Boolean.TRUE.equals(wasNight)) {
                        changed |= fire(v, r, p, null);
                    }
                }
                case "every_seconds" -> {
                    long period = (long) Math.max(5, r.value) * 20;
                    if (now - Math.max(r.lastFired, r.created) >= period) {
                        changed |= fire(v, r, p, null);
                    }
                }
                case "after_seconds" -> {
                    if (r.lastFired == 0 && now - r.created >= (long) Math.max(1, r.value) * 20) {
                        r.once = true;
                        changed |= fire(v, r, p, null);
                    }
                }
                default -> {
                    // event triggers handled by onHurt
                }
            }
        }
        if (changed) {
            save(level.getServer());
        }
    }

    /** Someone got hurt (server thread, from the damage event). */
    public static void onHurt(LivingEntity victim, Entity attacker) {
        if (attacker == null || RULES.isEmpty()) {
            return;
        }
        ServerLevel level = (ServerLevel) victim.level();
        if (victim instanceof ServerPlayer p) {
            for (Map.Entry<UUID, List<Rule>> e : RULES.entrySet()) {
                if (e.getValue().isEmpty()) {
                    continue;
                }
                if (!(level.getEntity(e.getKey()) instanceof VillagerEntityMCA v) || v.distanceTo(p) > 48) {
                    continue;
                }
                boolean changed = false;
                for (Rule r : e.getValue()) {
                    if (r.when.equals("player_attacked") && p.getUUID().toString().equals(r.player) && attacker != v && matches(r, attacker)) {
                        changed |= fire(v, r, p, attacker);
                    }
                }
                if (changed) {
                    save(level.getServer());
                }
            }
        } else if (victim instanceof VillagerEntityMCA v) {
            boolean changed = false;
            for (Rule r : of(v.getUUID())) {
                if (r.when.equals("i_am_attacked") && matches(r, attacker)) {
                    changed |= fire(v, r, player(level, r.player), attacker);
                }
            }
            if (changed) {
                save(level.getServer());
            }
        }
    }

    private static boolean matches(Rule r, Entity e) {
        String f = r.filter == null ? "hostile" : r.filter.toLowerCase(Locale.ROOT).trim();
        return switch (f) {
            case "", "any", "anything", "anyone" -> true;
            case "hostile", "monsters", "mobs" -> e instanceof Enemy;
            case "players", "player" -> e instanceof ServerPlayer;
            case "villagers", "villager" -> e instanceof VillagerEntityMCA;
            default -> {
                String ff0 = ChatRouting.norm(f);
                if (ff0.startsWith("village ") || ff0.startsWith("villagers of ") || ff0.startsWith("villagers from ") || ff0.endsWith(" villagers")) {
                    String village = ff0.replaceFirst("^(villagers of |villagers from |village )", "").replaceFirst(" villagers$", "").replace(" village", "").trim();
                    yield !village.isEmpty() && e instanceof VillagerEntityMCA o && Relations.home(o)
                            .map(h -> h.getName() != null && ChatRouting.norm(h.getName()).contains(village)).orElse(false);
                }
                String name = e instanceof ServerPlayer sp ? sp.getScoreboardName() : e.getName().getString();
                String type = net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).getPath();
                String n = ChatRouting.norm(name);
                String ff = ChatRouting.norm(f);
                yield n.equals(ff) || n.startsWith(ff + " ") || type.equals(ff.replace(' ', '_')) || type.equals(ff.replace(" ", ""));
            }
        };
    }

    private static boolean fire(VillagerEntityMCA v, Rule r, ServerPlayer p, Entity subject) {
        long now = v.level().getGameTime();
        if (now - r.lastFired < 40) {
            return false; // at most every 2 seconds
        }
        if (r.action.equals("attack") && Combat.fighting(v, subject)) {
            return false; // already on it
        }
        if (r.minHearts != Integer.MIN_VALUE && (p == null || Relations.hearts(v, p) < r.minHearts)) {
            return false;
        }
        if (r.onlyIfArmed && !Combat.armed(v)) {
            Combat.drawWeapon(v);
            if (!Combat.armed(v)) {
                return false;
            }
        }
        ServerPlayer owner = player((ServerLevel) v.level(), r.owner);
        if (owner == null) {
            return false; // whoever gave the order is offline: it waits
        }
        if (r.action.equals("follow") && Policy.check(Policy.Order.FOLLOW, v, owner) != null
                || !r.action.equals("attack") && Policy.outlaw(v, owner)) {
            return false; // trust is gone (or the owner became an outlaw)
        }
        String result = act(v, r, owner, subject);
        r.lastFired = now;
        McaAiExpansion.LOG.info("[rules] {} {} fired on {} -> {}", v.getName().getString(), r.id,
                subject == null ? "-" : subject.getName().getString(), result);
        if (r.once) {
            RULES.getOrDefault(v.getUUID(), new ArrayList<>()).remove(r);
        }
        return true;
    }

    private static String act(VillagerEntityMCA v, Rule r, ServerPlayer asker, Entity subject) {
        switch (r.action) {
            case "attack" -> {
                if (subject == null || subject == v || subject == asker && !r.when.equals("i_am_attacked")) {
                    return "nothing to attack";
                }
                String no = Policy.attack(v, asker, subject, r.when.equals("i_am_attacked"));
                if (no != null) {
                    return "refused: " + no;
                }
                Combat.attack(v, subject);
                return "attacking";
            }
            case "flee" -> {
                if (subject != null) {
                    Combat.flee(v, subject);
                }
                return "fleeing";
            }
            case "follow" -> {
                if (asker != null) {
                    v.getVillagerBrain().setMoveState(MoveState.FOLLOW, asker);
                }
                return "following";
            }
            case "stay" -> {
                v.getVillagerBrain().setMoveState(MoveState.STAY, asker);
                return "staying";
            }
            case "move_freely" -> {
                v.getVillagerBrain().setMoveState(MoveState.MOVE, asker);
                return "moving freely";
            }
            case "go_home" -> {
                v.getResidency().goHome(asker);
                return "going home";
            }
            case "draw_weapon" -> {
                return "holding " + Tools.stack(Combat.drawWeapon(v));
            }
            case "put_away_weapon" -> {
                return Combat.putAwayWeapon(v) ? "weapon away" : "nothing to put away";
            }
            case "say" -> {
                if (!r.text.isBlank()) {
                    com.mcaaiexpansion.ai.Speech.say(v, Component.literal(r.text));
                }
                return "said it";
            }
            case "think" -> {
                long now = v.level().getGameTime();
                long cd = Config.get(Config.RULES_WAKE_COOLDOWN::get, 15) * 20L;
                if (asker == null || now - LAST_WAKE.getOrDefault(v.getUUID(), -cd) < cd) {
                    return "too soon to think again";
                }
                LAST_WAKE.put(v.getUUID(), now);
                String what = "standing order " + r.id + " (" + r.describe() + ") just triggered"
                        + (subject == null ? "" : ": " + describe(subject, v)) + (r.text.isBlank() ? "" : ". Your note: " + r.text);
                Brain.event(asker, v, what);
                return "thinking";
            }
            default -> {
                return "unknown action";
            }
        }
    }

    static String describe(Entity e, VillagerEntityMCA v) {
        String name = e instanceof ServerPlayer sp ? sp.getScoreboardName() : e.getName().getString();
        return name + " " + (int) e.distanceTo(v) + "m " + Tools.dir(v, e);
    }

    private static ServerPlayer player(ServerLevel level, String uuid) {
        if (uuid == null || uuid.isEmpty()) {
            return null;
        }
        try {
            return level.getServer().getPlayerList().getPlayer(UUID.fromString(uuid));
        } catch (Exception e) {
            return null;
        }
    }

    private Rules() {
    }
}
