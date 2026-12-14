package com.mcaaiexpansion.ai;

import com.mcaaiexpansion.Config;
import com.mcaaiexpansion.McaAiExpansion;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.ai.Chore;
import net.conczin.mca.entity.ai.MoveState;
import net.conczin.mca.registry.ProfessionsMCA;
import net.conczin.mca.server.world.data.Village;
import net.conczin.mca.server.world.data.VillageManager;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.animal.IronGolem;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.phys.AABB;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Village defence: a mob going for any villager calls out the village's guards and archers. Every second, per village,
 * the mobs after its villagers are tracked (until killed, gone from the village, or out of reach), and the defenders
 * are shared out between them: swordsmen and archers each on their own, so with four mobs and four of each every mob
 * gets one of each; with one mob, all of them go for it. The closest defenders are picked, and a defender keeps its
 * mob unless the split gets uneven by two or more. A defender who gets no closer for ten seconds (thirty from further
 * off; and is not in reach) gives that mob up; a mob nobody can reach is let go. Fighting and running away is Combat
 * (personality decides).
 * <p>
 * Defenders come from anywhere in the village and drop what they are doing: they get out of bed, and a march, post,
 * patrol, build or chore waits (nothing is cancelled). They stay up and ready where they are until the village has had
 * no mob to chase for 30 seconds, then go back to it. Who does not come, and why, is logged once per alarm.
 */
public final class Defence {
    /** vip: it went for the village's mayor or monarch, who gets twice the defenders. */
    private record Threat(UUID mob, int village, String dimension, String name, long since, boolean vip) {
    }

    /** A player hitting another player (attacker -> who was hit, and when), for defending the village's own players. */
    private record Hit(UUID victim, long at) {
    }

    private static final Map<UUID, Hit> PLAYER_HITS = new ConcurrentHashMap<>(); // attacking player -> last hit on a player
    private static final long PLAYER_CALM = 600; // ticks without hitting a village player before a player stops being chased
    private static final Map<String, Object[]> RANKS = new ConcurrentHashMap<>(); // "village/player" -> {rank, until}

    private static final Map<UUID, Threat> THREATS = new ConcurrentHashMap<>();   // mob -> threat
    private static final Map<UUID, UUID> ASSIGN = new ConcurrentHashMap<>();      // defender -> mob
    private static final Map<UUID, double[]> PROGRESS = new ConcurrentHashMap<>(); // defender -> {closest distance, game time}
    private static final Map<String, Long> GAVE_UP = new ConcurrentHashMap<>();   // "defender/mob" -> until
    private static final Map<UUID, Long> IGNORE = new ConcurrentHashMap<>();      // mob -> until (out of reach)
    private static final int SEARCH = 24;     // blocks around the village border a mob is noticed in
    private static final int LET_GO = 64;     // blocks beyond the border a tracked mob is let go
    /** Tries on a mob that got nobody near it. Cleared once someone does, or the mob moves on. */
    private static final class Futile {
        int tries;   // defenders that gave up since the last one in reach
        int rounds;  // how often the village let it be
        BlockPos at; // where it was then
    }

    private static final Map<UUID, Futile> FUTILE = new ConcurrentHashMap<>();
    private static final long LONGEST_BREAK = 12000; // ticks: 10 minutes
    private static final long STUCK = 200;    // ticks without getting closer before a defender gives a mob up
    private static final long STUCK_FAR = 600; // the same from over 16 blocks off: the way round a castle or down its stairs takes longer
    private static final long SAFE = 600;     // ticks without a mob to chase before the defenders go back to what they were doing
    private static final long WALK_BACK = 2400; // ticks at most to walk back to where a chore was left off
    private static final int HOLD = 6;        // blocks: walks further than this are dropped while it stands ready

    /** Called out; chore: where it left off a chore (walked back to afterwards), or null. */
    private record Call(String village, GlobalPos chore) {
    }

    private record Back(GlobalPos to, long until) {
    }

    private record Skip(String village, String why) {
    }

    private static final Map<String, Long> ALERT = new ConcurrentHashMap<>();     // "dimension/village" -> last time there was a mob to chase
    private static final Map<UUID, Call> CALLED = new ConcurrentHashMap<>();      // defender -> called out until it is safe
    private static final Map<UUID, Back> RETURNING = new ConcurrentHashMap<>();   // defender -> walking back to its chore
    private static final Map<UUID, Skip> SKIPPED = new ConcurrentHashMap<>();     // defender -> why it did not come (logged)
    private static final long GIVE_UP = 1200; // ticks a defender leaves a mob it could not reach

    /** Every server tick; does its work once a second. */
    public static void tick(MinecraftServer server) {
        if (server.getTickCount() % 20 != 7) {
            return;
        }
        if (!Config.get(Config.POLICY_VILLAGE_DEFENCE::get, true)) {
            if (!ALERT.isEmpty() || !CALLED.isEmpty() || !RETURNING.isEmpty() || !THREATS.isEmpty()) {
                reset(); // turned off during an alarm: nobody stays called out (their defence fights run out in seconds)
            }
            return;
        }
        long now = server.overworld().getGameTime();
        GAVE_UP.values().removeIf(t -> t < now);
        IGNORE.values().removeIf(t -> t < now);
        if (now % 1200 < 20) {
            FUTILE.keySet().removeIf(id -> !THREATS.containsKey(id) && !IGNORE.containsKey(id));
        }
        PLAYER_HITS.values().removeIf(h -> now - h.at() > PLAYER_CALM);
        RANKS.values().removeIf(c -> (long) c[1] < now);
        for (ServerLevel level : server.getAllLevels()) {
            String dim = level.dimension().location().toString();
            for (Village village : VillageManager.get(level)) {
                try {
                    defend(level, dim, village, now);
                } catch (RuntimeException ex) {
                    McaAiExpansion.LOG.warn("[defence] {} failed", village.getName(), ex);
                }
            }
        }
        // not per village: also for one that is unloaded or gone by now, so nobody stays called out
        for (Map.Entry<String, Long> a : ALERT.entrySet()) {
            if (now - a.getValue() > SAFE) {
                ALERT.remove(a.getKey());
                safe(server, a.getKey(), now);
            }
        }
    }

    /** No mob to chase for a while: everyone called out goes back to what they were doing. */
    private static void safe(MinecraftServer server, String key, long now) {
        SKIPPED.values().removeIf(s -> s.village().equals(key));
        for (Map.Entry<UUID, Call> e : CALLED.entrySet()) {
            if (!e.getValue().village().equals(key)) {
                continue;
            }
            UUID id = e.getKey();
            CALLED.remove(id);
            GlobalPos chore = e.getValue().chore();
            if (chore != null) {
                RETURNING.put(id, new Back(chore, now + WALK_BACK));
            }
            for (ServerLevel level : server.getAllLevels()) {
                if (level.getEntity(id) instanceof VillagerEntityMCA v) {
                    release(v);
                    Travel.forget(v); // whatever it walks to next is a new walk
                    McaAiExpansion.LOG.info("[defence] {}: safe for {} seconds, back to {}", v.getName().getString(), SAFE / 20, doing(v));
                    break;
                }
            }
        }
    }

    /** What it is doing (or goes back to), in words. */
    private static String doing(VillagerEntityMCA v) {
        Chore chore = v.getVillagerBrain().getCurrentJob();
        return v.isSleeping() ? "sleeping" : March.active(v) ? "its march" : com.mcaaiexpansion.build.Builds.activeJobOf(v).isPresent() ? "building"
                : Duties.post(v) != null ? "its post" : chore != null && chore != Chore.NONE ? "its chore"
                : !Patrols.route(v).isEmpty() ? "its patrol" : "its own day or night";
    }

    /** Sent after a mob: out of bed, and whatever it was doing waits until the village is safe. */
    private static void call(VillagerEntityMCA v, String key) {
        SKIPPED.remove(v.getUUID());
        if (!CALLED.containsKey(v.getUUID())) {
            Back back = RETURNING.remove(v.getUUID()); // called again on the way back to its chore: still back to that spot
            Chore chore = v.getVillagerBrain().getCurrentJob();
            GlobalPos spot = back != null ? back.to() : chore != null && chore != Chore.NONE && !Contracts.has(v)
                    ? GlobalPos.of(v.level().dimension(), v.blockPosition()) : null; // paid work has its own area to go back to
            McaAiExpansion.LOG.info("[defence] {} is called out (was: {})", v.getName().getString(), doing(v));
            CALLED.put(v.getUUID(), new Call(key, spot));
        }
        if (v.isSleeping()) {
            v.stopSleeping();
        }
    }

    /** Every 10 ticks per guard (server thread): awake and ready while called out; then back to a chore it left. */
    public static void tick(VillagerEntityMCA v) {
        UUID id = v.getUUID();
        MoveState ms = v.getVillagerBrain().getMoveState();
        if (CALLED.containsKey(id)) {
            if (ms == MoveState.STAY) { // a player told it to stay meanwhile
                CALLED.remove(id);
                release(v);
                return;
            }
            if (Combat.fleeing(v) || Combat.recovering(v)) {
                return; // hurt: it may rest
            }
            // MCA's bedtime leaves someone woken less than 5 seconds ago alone, so it does not lie down again meanwhile
            v.getBrain().setMemory(MemoryModuleType.LAST_WOKEN, v.level().getGameTime() - 1);
            if (v.isSleeping()) {
                v.stopSleeping();
            }
            if (ms != MoveState.MOVE || ASSIGN.containsKey(id) || Combat.fighting(v) || v.getVillagerBrain().isPanicking()
                    || v.getBrain().hasMemoryValue(MemoryModuleType.ATTACK_TARGET)) {
                return;
            }
            // nothing to chase right now: it stands ready instead of strolling, patrolling or going home to bed
            v.getBrain().getMemory(MemoryModuleType.WALK_TARGET).ifPresent(w -> {
                if (!w.getTarget().currentBlockPosition().closerThan(v.blockPosition(), HOLD)) {
                    v.getBrain().eraseMemory(MemoryModuleType.WALK_TARGET);
                    v.getNavigation().stop();
                }
            });
            return;
        }
        Back b = RETURNING.get(id);
        if (b == null || Combat.fighting(v) || v.isSleeping()) {
            if (b != null && v.level().getGameTime() > b.until()) {
                RETURNING.remove(id);
            }
            return;
        }
        Chore chore = v.getVillagerBrain().getCurrentJob();
        if (ms != MoveState.MOVE || chore == null || chore == Chore.NONE || !b.to().dimension().equals(v.level().dimension())
                || v.level().getGameTime() > b.until() || Travel.walk(v, b.to().pos(), 0.6F, 8)) {
            RETURNING.remove(id); // there (or the chore is over, or it was told something else)
        }
    }

    /** Called out to defend the village (until it has been safe for a while): its march, post, patrol and work wait. */
    public static boolean called(VillagerEntityMCA v) {
        return CALLED.containsKey(v.getUUID());
    }

    /** Chores wait: called out, or still on the way back to where the chore was left off. */
    public static boolean choreWaits(VillagerEntityMCA v) {
        return CALLED.containsKey(v.getUUID()) || RETURNING.containsKey(v.getUUID());
    }

    /** Why this guard or archer does not come, or null if it does. */
    private static String whyNot(VillagerEntityMCA v, AABB around) {
        if (v.isBaby()) {
            return "still a child";
        }
        if (!around.contains(v.position())) {
            return "outside the village";
        }
        if (Combat.fleeing(v)) {
            return "running away, hurt";
        }
        if (Combat.recovering(v)) {
            return "ran from a fight and is still healing";
        }
        if (v.getVillagerBrain().getMoveState() == MoveState.STAY) {
            return "told to stay where they are";
        }
        if (Combat.fightingOther(v)) {
            return "already in a fight of their own (a player's order, or a mob at their post)";
        }
        return null;
    }

    /** Logged once per alarm for each reason. */
    private static void skipped(VillagerEntityMCA v, String key, String why) {
        Skip was = SKIPPED.put(v.getUUID(), new Skip(key, why));
        if (was == null || !was.why().equals(why)) {
            McaAiExpansion.LOG.info("[defence] {} ({}) does not come: {} [at {}, {} of {} health]", v.getName().getString(),
                    v.getProfession() == ProfessionsMCA.ARCHER ? "archer" : "guard", why, v.blockPosition().toShortString(),
                    (int) Math.ceil(v.getHealth()), (int) v.getMaxHealth());
        }
    }

    private static void defend(ServerLevel level, String dim, Village village, long now) {
        BoundingBox b = village.getBox();
        if (b == null || !level.hasChunksAt(b.minX(), b.minZ(), b.maxX(), b.maxZ()) && !level.hasChunkAt(new BlockPos(village.getCenter()))) {
            return;
        }
        AABB near = new AABB(b.minX() - SEARCH, level.getMinBuildHeight(), b.minZ() - SEARCH, b.maxX() + SEARCH + 1, level.getMaxBuildHeight(), b.maxZ() + SEARCH + 1);
        AABB around = near.inflate(LET_GO - SEARCH, 0, LET_GO - SEARCH);
        // the village's own players here (by their rank in it), and which of them lead it
        Map<UUID, Boolean> ours = new HashMap<>(); // player -> is mayor or monarch
        for (net.minecraft.server.level.ServerPlayer p : level.getEntitiesOfClass(net.minecraft.server.level.ServerPlayer.class, near,
                p -> p.isAlive() && !p.isCreative() && !p.isSpectator())) {
            net.conczin.mca.resources.Rank r = rank(village, p, now);
            if (r != null && protects(r)) {
                ours.put(p.getUUID(), r.isAtLeast(net.conczin.mca.resources.Rank.MAYOR));
            }
        }
        // new threats: mobs going for a villager or one of the village's players
        for (Mob m : level.getEntitiesOfClass(Mob.class, near, m -> m.isAlive() && hostile(m)
                && (m.getTarget() instanceof VillagerEntityMCA || m.getTarget() != null && ours.containsKey(m.getTarget().getUUID())))) {
            Futile f = FUTILE.get(m.getUUID());
            if (f != null && f.at != null && !f.at.closerThan(m.blockPosition(), 8)) { // it got out of wherever it was
                FUTILE.remove(m.getUUID());
                IGNORE.remove(m.getUUID());
            }
            if (!THREATS.containsKey(m.getUUID()) && !IGNORE.containsKey(m.getUUID())) {
                boolean vip = Boolean.TRUE.equals(ours.get(m.getTarget().getUUID()));
                THREATS.put(m.getUUID(), new Threat(m.getUUID(), village.getId(), dim, m.getName().getString(), now, vip));
                McaAiExpansion.LOG.info("[defence] {} is attacking {}{} in {}: calling the guards", m.getName().getString(),
                        m.getTarget().getName().getString(), vip ? " (who leads the village)" : "", village.getName());
            }
        }
        // players hitting one of the village's players (never its mayor or monarch, and only where PvP is on)
        if (!ours.isEmpty() && level.getServer().isPvpAllowed() && Config.get(Config.POLICY_DEFEND_AGAINST_PLAYERS::get, true)) {
            for (Map.Entry<UUID, Hit> h : PLAYER_HITS.entrySet()) {
                if (now - h.getValue().at() > 40 || !ours.containsKey(h.getValue().victim()) || THREATS.containsKey(h.getKey())
                        || IGNORE.containsKey(h.getKey())) {
                    continue;
                }
                if (!(level.getEntity(h.getKey()) instanceof net.minecraft.server.level.ServerPlayer a) || !a.isAlive() || a.isCreative()
                        || a.isSpectator() || !around.contains(a.position())) {
                    continue;
                }
                net.conczin.mca.resources.Rank ar = rank(village, a, now);
                if (ar != null && ar.isAtLeast(net.conczin.mca.resources.Rank.MAYOR)) {
                    continue; // the guards do not turn on their own leader
                }
                boolean vip = Boolean.TRUE.equals(ours.get(h.getValue().victim()));
                Entity victim = level.getEntity(h.getValue().victim());
                THREATS.put(a.getUUID(), new Threat(a.getUUID(), village.getId(), dim, a.getScoreboardName(), now, vip));
                McaAiExpansion.LOG.info("[defence] {} is attacking {}{} in {}: calling the guards", a.getScoreboardName(),
                        victim == null ? "a player" : victim.getName().getString(), vip ? " (who leads the village)" : "", village.getName());
            }
        }
        // this village's threats still worth chasing
        List<net.minecraft.world.entity.LivingEntity> threats = new ArrayList<>();
        Map<UUID, Integer> weight = new HashMap<>();
        for (Threat t : THREATS.values()) {
            if (t.village() != village.getId() || !t.dimension().equals(dim)) {
                continue;
            }
            Entity e = level.getEntity(t.mob());
            if (!(e instanceof net.minecraft.world.entity.LivingEntity m) || !m.isAlive() || !around.contains(m.position())) {
                drop(t.mob(), e instanceof net.minecraft.world.entity.LivingEntity m && !m.isAlive() ? "killed" : e == null ? "gone" : "left the village");
            } else if (m instanceof Player p && (p.isCreative() || p.isSpectator() || now - PLAYER_HITS.getOrDefault(p.getUUID(), new Hit(null, 0)).at() > PLAYER_CALM)) {
                drop(t.mob(), "stopped attacking");
            } else {
                threats.add(m);
                weight.put(m.getUUID(), t.vip() ? 2 : 1);
            }
        }
        if (threats.isEmpty()) {
            return;
        }
        String key = dim + "/" + village.getId();
        if (ALERT.put(key, now) == null) {
            List<UUID> all = village.getResidentsUUIDs().toList();
            long missing = all.stream().filter(id -> level.getEntity(id) == null).count();
            if (missing > 0) {
                McaAiExpansion.LOG.info("[defence] {}: {} of {} residents are not loaded here (elsewhere, or no player near them), so any guards among them cannot come",
                        village.getName(), missing, all.size());
            }
        }
        List<VillagerEntityMCA> swords = new ArrayList<>(), bows = new ArrayList<>();
        for (VillagerEntityMCA v : village.getResidents(level)) {
            if (!v.isAlive() || !v.isGuard()) {
                release(v);
                continue;
            }
            String why = whyNot(v, around);
            if (why != null) {
                release(v);
                skipped(v, key, why);
                continue;
            }
            (v.getProfession() == ProfessionsMCA.ARCHER ? bows : swords).add(v);
        }
        for (net.minecraft.world.entity.LivingEntity m : threats) {
            if (m instanceof net.minecraft.server.level.ServerPlayer p) {
                for (VillagerEntityMCA v : concat(swords, bows)) {
                    if (Relations.family(v, p) != null) {
                        GAVE_UP.put(v.getUUID() + "/" + p.getUUID(), now + 100); // not against its own family
                    }
                }
            }
        }
        share(swords, threats, weight, false);
        share(bows, threats, weight, true);
        for (VillagerEntityMCA v : concat(swords, bows)) {
            if (ASSIGN.containsKey(v.getUUID())) {
                call(v, key);
            } else {
                skipped(v, key, "could not get to any of the mobs");
            }
        }
        // nobody left who could reach a mob: let it go for a while
        for (net.minecraft.world.entity.LivingEntity m : threats) {
            boolean someone = false;
            for (VillagerEntityMCA v : swords.isEmpty() && bows.isEmpty() ? List.<VillagerEntityMCA>of() : concat(swords, bows)) {
                if (!GAVE_UP.containsKey(v.getUUID() + "/" + m.getUUID())) {
                    someone = true;
                    break;
                }
            }
            // they give up one by one and try again after a minute: as many tries as there are defenders, none of them near it, counts too
            Futile f = FUTILE.get(m.getUUID());
            int defenders = swords.size() + bows.size();
            if (defenders > 0 && (!someone || f != null && f.tries >= defenders)) {
                if (f == null) {
                    FUTILE.put(m.getUUID(), f = new Futile());
                }
                f.tries = 0;
                f.at = m.blockPosition();
                IGNORE.put(m.getUUID(), now + Math.min(LONGEST_BREAK, GIVE_UP << Math.min(4, f.rounds++)));
                drop(m.getUUID(), "out of reach of every defender");
            }
        }
        // chase, and give up on mobs a defender cannot get to
        for (VillagerEntityMCA v : concat(swords, bows)) {
            UUID mid = ASSIGN.get(v.getUUID());
            Entity e = mid == null ? null : level.getEntity(mid);
            if (!(e instanceof net.minecraft.world.entity.LivingEntity m)) {
                continue;
            }
            boolean archer = bows.contains(v);
            double d = v.distanceTo(m);
            boolean inReach = archer ? d < 18 && v.hasLineOfSight(m) : d < 2.5 + m.getBbWidth();
            double[] p = PROGRESS.computeIfAbsent(v.getUUID(), k -> new double[]{d, now});
            if (inReach) {
                FUTILE.remove(m.getUUID());
            }
            if (inReach || d < p[0] - 1) {
                p[0] = d;
                p[1] = now;
            } else if (now - p[1] > (d > 16 ? STUCK_FAR : STUCK)) {
                GAVE_UP.put(v.getUUID() + "/" + m.getUUID(), now + GIVE_UP);
                FUTILE.computeIfAbsent(m.getUUID(), k -> new Futile()).tries++;
                McaAiExpansion.LOG.info("[defence] {} cannot get at {} ({} blocks away): leaves it to the others", v.getName().getString(),
                        m.getName().getString(), (int) d);
                release(v);
                continue;
            }
            Combat.defend(v, m);
        }
    }

    /**
     * Share one kind of defender out between the mobs: keep who they are on, even out (a mob with two or more fewer
     * than another gets one moved over, the one closest to it), then the free ones go, closest first, to the mobs with
     * the fewest.
     */
    private static void share(List<VillagerEntityMCA> defenders, List<net.minecraft.world.entity.LivingEntity> mobs, Map<UUID, Integer> weight, boolean archers) {
        if (defenders.isEmpty()) {
            return;
        }
        Map<UUID, List<VillagerEntityMCA>> on = new HashMap<>();
        for (net.minecraft.world.entity.LivingEntity m : mobs) {
            on.put(m.getUUID(), new ArrayList<>());
        }
        List<VillagerEntityMCA> free = new ArrayList<>();
        for (VillagerEntityMCA v : defenders) {
            UUID cur = ASSIGN.get(v.getUUID());
            if (cur != null && on.containsKey(cur) && !gaveUp(v, cur)) {
                on.get(cur).add(v);
            } else {
                free.add(v);
            }
        }
        // even out
        // a mob going for the mayor or monarch counts its defenders at half, so it ends up with about twice as many
        java.util.function.ToIntFunction<net.minecraft.world.entity.LivingEntity> load = m -> on.get(m.getUUID()).size() * 2 / weight.getOrDefault(m.getUUID(), 1);
        for (int guard = 0; guard < defenders.size(); guard++) {
            net.minecraft.world.entity.LivingEntity few = null, many = null;
            for (net.minecraft.world.entity.LivingEntity m : mobs) {
                int n = load.applyAsInt(m);
                if (few == null || n < load.applyAsInt(few)) {
                    few = m;
                }
                if (many == null || n > load.applyAsInt(many)) {
                    many = m;
                }
            }
            if (few == null || load.applyAsInt(many) - load.applyAsInt(few) < 4 || on.get(many.getUUID()).isEmpty()) {
                break;
            }
            VillagerEntityMCA move = null;
            for (VillagerEntityMCA v : on.get(many.getUUID())) {
                if (!gaveUp(v, few.getUUID()) && (move == null || v.distanceToSqr(few) < move.distanceToSqr(few))) {
                    move = v;
                }
            }
            if (move == null) {
                break;
            }
            on.get(many.getUUID()).remove(move);
            on.get(few.getUUID()).add(move);
            assign(move, few, archers);
        }
        // the free ones: closest to the mobs with the fewest
        while (!free.isEmpty()) {
            int fewest = Integer.MAX_VALUE;
            for (net.minecraft.world.entity.LivingEntity m : mobs) {
                fewest = Math.min(fewest, load.applyAsInt(m));
            }
            VillagerEntityMCA best = null;
            net.minecraft.world.entity.LivingEntity to = null;
            for (int extra = 0; best == null && fewest + extra <= defenders.size() * 2 + 2; extra++) {
                for (net.minecraft.world.entity.LivingEntity m : mobs) {
                    if (load.applyAsInt(m) != fewest + extra) {
                        continue;
                    }
                    for (VillagerEntityMCA v : free) {
                        if (!gaveUp(v, m.getUUID()) && (best == null || v.distanceToSqr(m) < best.distanceToSqr(to))) {
                            best = v;
                            to = m;
                        }
                    }
                }
            }
            if (best == null) {
                for (VillagerEntityMCA v : free) {
                    release(v); // gave up on every mob
                }
                break;
            }
            free.remove(best);
            on.get(to.getUUID()).add(best);
            assign(best, to, archers);
        }
    }

    private static void assign(VillagerEntityMCA v, net.minecraft.world.entity.LivingEntity m, boolean archer) {
        UUID was = ASSIGN.put(v.getUUID(), m.getUUID());
        if (!m.getUUID().equals(was)) {
            PROGRESS.remove(v.getUUID());
            McaAiExpansion.LOG.info("[defence] {} ({}) goes for {} ({} blocks away)", v.getName().getString(), archer ? "archer" : "guard",
                    m.getName().getString(), (int) v.distanceTo(m));
        }
    }

    private static boolean gaveUp(VillagerEntityMCA v, UUID mob) {
        return GAVE_UP.containsKey(v.getUUID() + "/" + mob);
    }

    /** Off defence duty (its defence fight ends; a fight a player asked for is left alone). */
    private static void release(VillagerEntityMCA v) {
        if (ASSIGN.remove(v.getUUID()) != null) {
            PROGRESS.remove(v.getUUID());
            Combat.endDefence(v);
        }
    }

    private static void drop(UUID mob, String why) {
        Threat t = THREATS.remove(mob);
        if (t != null) {
            McaAiExpansion.LOG.info("[defence] {} no longer chased: {}", t.name(), why);
        }
        ASSIGN.entrySet().removeIf(e -> {
            if (e.getValue().equals(mob)) {
                PROGRESS.remove(e.getKey());
                return true;
            }
            return false;
        });
        // their defence fights end on their own: Combat drops a fight whose target is dead or gone, and a living one
        // runs out once it is not renewed
    }

    /** A player hit another player: remembered for a little while, for defending the village's own players. */
    public static void playerHit(Player victim, Entity attacker) {
        if (attacker instanceof Player a && a != victim && !victim.level().isClientSide()) {
            PLAYER_HITS.put(a.getUUID(), new Hit(victim.getUUID(), victim.level().getServer().overworld().getGameTime()));
        }
    }

    private static final Map<UUID, List<Long>> SLIPS = new ConcurrentHashMap<>(); // player -> recent hits on villagers forgiven

    /**
     * One of the village's own players hit a villager (a swing that went wrong in a brawl): MCA would have every guard
     * near count it and, after a few, turn on that player, even its mayor in the middle of a fight against someone else.
     * The first few hits in a minute are taken as accidents and undone (2 for the village's players, 5 for its mayor or
     * monarch); hitting villagers again and again still brings MCA's warnings and guards as usual.
     */
    public static void villagerHit(VillagerEntityMCA victim, Entity attacker) {
        if (!(attacker instanceof net.minecraft.server.level.ServerPlayer p) || !(victim.level() instanceof ServerLevel level)
                || !Config.get(Config.POLICY_VILLAGE_DEFENCE::get, true)) {
            return;
        }
        Village village = Relations.home(victim).orElse(null);
        if (village == null) {
            return;
        }
        long now = level.getServer().overworld().getGameTime();
        net.conczin.mca.resources.Rank r = rank(village, p, now);
        if (r == null || !protects(r)) {
            return;
        }
        int allowed = r.isAtLeast(net.conczin.mca.resources.Rank.MAYOR) ? 5 : 2;
        List<Long> slips = SLIPS.computeIfAbsent(p.getUUID(), k -> new java.util.concurrent.CopyOnWriteArrayList<>());
        slips.removeIf(t -> now - t > 1200);
        if (slips.size() >= allowed) {
            return; // not an accident any more: MCA's own rules
        }
        slips.add(now);
        int calmed = 0;
        for (VillagerEntityMCA v : level.getEntitiesOfClass(VillagerEntityMCA.class, victim.getBoundingBox().inflate(32))) {
            var bounty = v.getBrain().getMemory(net.conczin.mca.entity.ai.MemoryModuleTypeMCA.SMALL_BOUNTY);
            if (bounty.isPresent() && bounty.get() > 0) {
                v.getBrain().setMemory(net.conczin.mca.entity.ai.MemoryModuleTypeMCA.SMALL_BOUNTY, bounty.get() - 1);
            }
            if (v.getBrain().getMemory(MemoryModuleType.ATTACK_TARGET).filter(t -> t == p).isPresent() && !Combat.fighting(v, p)) {
                v.getBrain().eraseMemory(MemoryModuleType.ATTACK_TARGET);
                calmed++;
            }
        }
        McaAiExpansion.LOG.info("[defence] {} hit {} ({} of {} forgiven this minute as an accident{})", p.getScoreboardName(),
                victim.getName().getString(), slips.size(), allowed, calmed > 0 ? ", " + calmed + " guards stood down" : "");
    }

    /** The player's rank in the village (checked at most every 10 seconds). */
    private static net.conczin.mca.resources.Rank rank(Village village, net.minecraft.server.level.ServerPlayer p, long now) {
        String k = village.getId() + "/" + p.getUUID();
        Object[] c = RANKS.get(k);
        if (c != null && (long) c[1] > now) {
            return (net.conczin.mca.resources.Rank) c[0];
        }
        net.conczin.mca.resources.Rank r;
        try {
            r = net.conczin.mca.resources.Tasks.getRank(village, p);
        } catch (Throwable t) {
            r = null;
        }
        RANKS.put(k, new Object[]{r, now + 200});
        return r;
    }

    /** Whether a player of this rank is one of the village's own, defended by its guards. */
    private static boolean protects(net.conczin.mca.resources.Rank r) {
        String from = Config.get(Config.POLICY_DEFEND_PLAYERS_RANK::get, "peasant").trim().toUpperCase(java.util.Locale.ROOT);
        if (from.equals("NONE") || from.isEmpty()) {
            return false;
        }
        try {
            return r.isAtLeast(net.conczin.mca.resources.Rank.valueOf(from));
        } catch (IllegalArgumentException e) {
            return r.isAtLeast(net.conczin.mca.resources.Rank.PEASANT);
        }
    }

    /** A mob worth defending against: not a villager, golem, player or someone's pet. */
    private static boolean hostile(Mob m) {
        return !(m instanceof VillagerEntityMCA) && !(m instanceof IronGolem) && !(m instanceof OwnableEntity o && o.getOwnerUUID() != null);
    }

    private static List<VillagerEntityMCA> concat(List<VillagerEntityMCA> a, List<VillagerEntityMCA> b) {
        List<VillagerEntityMCA> out = new ArrayList<>(a);
        out.addAll(b);
        return out;
    }

    public static void forgetVillager(UUID id) {
        CALLED.remove(id);
        RETURNING.remove(id);
        SKIPPED.remove(id);
        ASSIGN.remove(id);
        PROGRESS.remove(id);
    }

    public static void reset() {
        ALERT.clear();
        CALLED.clear();
        RETURNING.clear();
        SKIPPED.clear();
        THREATS.clear();
        ASSIGN.clear();
        PROGRESS.clear();
        GAVE_UP.clear();
        IGNORE.clear();
        FUTILE.clear();
        PLAYER_HITS.clear();
        RANKS.clear();
        SLIPS.clear();
    }

    private Defence() {
    }
}
