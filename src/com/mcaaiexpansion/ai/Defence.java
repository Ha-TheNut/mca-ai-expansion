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
    private record Threat(UUID mob, int village, String dimension, String name, long since) {
    }

    private static final Map<UUID, Threat> THREATS = new ConcurrentHashMap<>();   // mob -> threat
    private static final Map<UUID, UUID> ASSIGN = new ConcurrentHashMap<>();      // defender -> mob
    private static final Map<UUID, double[]> PROGRESS = new ConcurrentHashMap<>(); // defender -> {closest distance, game time}
    private static final Map<String, Long> GAVE_UP = new ConcurrentHashMap<>();   // "defender/mob" -> until
    private static final Map<UUID, Long> IGNORE = new ConcurrentHashMap<>();      // mob -> until (out of reach)
    private static final int SEARCH = 24;     // blocks around the village border a mob is noticed in
    private static final int LET_GO = 64;     // blocks beyond the border a tracked mob is let go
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
        // new threats: mobs going for a villager
        for (Mob m : level.getEntitiesOfClass(Mob.class, near, m -> m.isAlive() && m.getTarget() instanceof VillagerEntityMCA && hostile(m))) {
            if (!THREATS.containsKey(m.getUUID()) && !IGNORE.containsKey(m.getUUID())) {
                THREATS.put(m.getUUID(), new Threat(m.getUUID(), village.getId(), dim, m.getName().getString(), now));
                McaAiExpansion.LOG.info("[defence] {} is attacking {} in {}: calling the guards", m.getName().getString(),
                        m.getTarget().getName().getString(), village.getName());
            }
        }
        // this village's threats still worth chasing
        List<Mob> threats = new ArrayList<>();
        for (Threat t : THREATS.values()) {
            if (t.village() != village.getId() || !t.dimension().equals(dim)) {
                continue;
            }
            Entity e = level.getEntity(t.mob());
            if (!(e instanceof Mob m) || !m.isAlive() || !around.contains(m.position())) {
                drop(t.mob(), e instanceof Mob m && !m.isAlive() ? "killed" : e == null ? "gone" : "left the village");
            } else {
                threats.add(m);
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
        share(swords, threats, false);
        share(bows, threats, true);
        for (VillagerEntityMCA v : concat(swords, bows)) {
            if (ASSIGN.containsKey(v.getUUID())) {
                call(v, key);
            } else {
                skipped(v, key, "could not get to any of the mobs");
            }
        }
        // nobody left who could reach a mob: let it go for a while
        for (Mob m : threats) {
            boolean someone = false;
            for (VillagerEntityMCA v : swords.isEmpty() && bows.isEmpty() ? List.<VillagerEntityMCA>of() : concat(swords, bows)) {
                if (!GAVE_UP.containsKey(v.getUUID() + "/" + m.getUUID())) {
                    someone = true;
                    break;
                }
            }
            if (!someone && !(swords.isEmpty() && bows.isEmpty())) {
                IGNORE.put(m.getUUID(), now + GIVE_UP);
                drop(m.getUUID(), "out of reach of every defender");
            }
        }
        // chase, and give up on mobs a defender cannot get to
        for (VillagerEntityMCA v : concat(swords, bows)) {
            UUID mid = ASSIGN.get(v.getUUID());
            Entity e = mid == null ? null : level.getEntity(mid);
            if (!(e instanceof Mob m)) {
                continue;
            }
            boolean archer = bows.contains(v);
            double d = v.distanceTo(m);
            boolean inReach = archer ? d < 18 && v.hasLineOfSight(m) : d < 2.5 + m.getBbWidth();
            double[] p = PROGRESS.computeIfAbsent(v.getUUID(), k -> new double[]{d, now});
            if (inReach || d < p[0] - 1) {
                p[0] = d;
                p[1] = now;
            } else if (now - p[1] > (d > 16 ? STUCK_FAR : STUCK)) {
                GAVE_UP.put(v.getUUID() + "/" + m.getUUID(), now + GIVE_UP);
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
    private static void share(List<VillagerEntityMCA> defenders, List<Mob> mobs, boolean archers) {
        if (defenders.isEmpty()) {
            return;
        }
        Map<UUID, List<VillagerEntityMCA>> on = new HashMap<>();
        for (Mob m : mobs) {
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
        for (int guard = 0; guard < defenders.size(); guard++) {
            Mob few = null, many = null;
            for (Mob m : mobs) {
                int n = on.get(m.getUUID()).size();
                if (few == null || n < on.get(few.getUUID()).size()) {
                    few = m;
                }
                if (many == null || n > on.get(many.getUUID()).size()) {
                    many = m;
                }
            }
            if (few == null || on.get(many.getUUID()).size() - on.get(few.getUUID()).size() < 2) {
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
            for (Mob m : mobs) {
                fewest = Math.min(fewest, on.get(m.getUUID()).size());
            }
            VillagerEntityMCA best = null;
            Mob to = null;
            for (int extra = 0; best == null && fewest + extra <= defenders.size(); extra++) {
                for (Mob m : mobs) {
                    if (on.get(m.getUUID()).size() != fewest + extra) {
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

    private static void assign(VillagerEntityMCA v, Mob m, boolean archer) {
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
    }

    private Defence() {
    }
}
