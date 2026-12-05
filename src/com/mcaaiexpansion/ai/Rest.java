package com.mcaaiexpansion.ai;

import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.ai.Chore;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Work stops at night, like a normal MCA day: building, chores and (for non-guards) guard posts pause at dusk so the
 * villager goes home to sleep and is not left working outside the walls in the dark; in the morning the work resumes.
 * Following a player is not affected. Real MCA guards and archers keep their night duty.
 */
public final class Rest {
    private record Paused(Chore chore, UUID assigner, net.minecraft.core.BlockPos where) {
    }

    private static final Map<UUID, Paused> CHORES = new ConcurrentHashMap<>();
    private static final Map<UUID, Duties.Post> POSTS = new ConcurrentHashMap<>();
    private static final java.util.Set<UUID> NIGHT_OK = ConcurrentHashMap.newKeySet();
    private static final Map<UUID, net.minecraft.core.BlockPos> WHERE = new ConcurrentHashMap<>();

    /** Where a chore was handed out (it is done around there, and resumed there in the morning). */
    public static void choreGiven(VillagerEntityMCA v) {
        WHERE.put(v.getUUID(), v.blockPosition());
    }

    /** Where the current chore was handed out, or null. */
    public static net.minecraft.core.BlockPos choreSpot(VillagerEntityMCA v) {
        return WHERE.get(v.getUUID());
    }

    /** A chore to be done around a chosen spot (paid work in an area). */
    public static void choreGivenAt(VillagerEntityMCA v, net.minecraft.core.BlockPos where) {
        WHERE.put(v.getUUID(), where);
    }

    /** Guards always work at night; others only after agreeing to (work_through_night). */
    public static boolean mayWorkAtNight(VillagerEntityMCA v) {
        return v.isGuard() || NIGHT_OK.contains(v.getUUID());
    }

    public static boolean agreedNightWork(VillagerEntityMCA v) {
        return NIGHT_OK.contains(v.getUUID());
    }

    public static void allowNightWork(VillagerEntityMCA v, boolean ok) {
        if (ok) {
            NIGHT_OK.add(v.getUUID());
        } else {
            NIGHT_OK.remove(v.getUUID());
        }
    }

    /** Attacked while working at night on request: drop it, run, home to bed. */
    public static void onHurt(VillagerEntityMCA v, net.minecraft.world.entity.Entity attacker) {
        if (attacker == null || v.isGuard() || !NIGHT_OK.contains(v.getUUID()) || !night(v.level())) {
            return;
        }
        NIGHT_OK.remove(v.getUUID());
        Combat.flee(v, attacker);
        tick(v); // pauses the work now that night work is off
        Speech.say(v, net.minecraft.network.chat.Component.translatable("mca_ai_expansion.rest.flee"));
        com.mcaaiexpansion.McaAiExpansion.LOG.info("[rest] {} was attacked during night work and went home", v.getName().getString());
    }

    /** Dusk to dawn (MCA villagers head to bed around dusk). */
    public static boolean night(Level level) {
        long t = level.getDayTime() % 24000;
        return t >= 12500 && t < 23500;
    }

    /**
     * Outside work hours: night, or (with Townstead) outside the villager's own scheduled work hours. Work for players
     * pauses then, unless the villager agreed to keep working (mayWorkAtNight).
     */
    public static boolean offHours(VillagerEntityMCA v) {
        if (night(v.level())) {
            return true;
        }
        int shift = AddonInfo.townsteadShift(v);
        return shift >= 0 && shift != 1;
    }

    public static boolean resting(VillagerEntityMCA v) {
        return CHORES.containsKey(v.getUUID()) || POSTS.containsKey(v.getUUID());
    }

    /** Every 100 ticks per villager (server thread). */
    public static void tick(VillagerEntityMCA v) {
        ServerLevel level = (ServerLevel) v.level();
        if (offHours(v) && !mayWorkAtNight(v)) {
            Chore job = v.getVillagerBrain().getCurrentJob();
            if (job != null && job != Chore.NONE && !CHORES.containsKey(v.getUUID())) {
                UUID who = v.getVillagerBrain().getJobAssigner().map(p -> p.getUUID()).orElse(null);
                CHORES.put(v.getUUID(), new Paused(job, who, WHERE.getOrDefault(v.getUUID(), v.blockPosition())));
                v.getVillagerBrain().abandonJob();
            }
            Duties.Post post = Duties.post(v);
            if (post != null && !v.isGuard() && !POSTS.containsKey(v.getUUID())) {
                POSTS.put(v.getUUID(), post);
                Duties.stopGuarding(v);
            }
            // at night they head home; off shift by day, Townstead's schedule decides where they go (meeting, free time)
            if (night(level) && (resting(v) || com.mcaaiexpansion.build.Builds.jobOf(v).isPresent())) {
                headBack(v, level);
            }
            return;
        }
        NIGHT_SPOT.remove(v.getUUID());
        ARRIVED.remove(v.getUUID());
        if (!offHours(v)) {
            NIGHT_OK.remove(v.getUUID()); // agreeing covers one stretch off work (a night, an evening): ask again next time
        }
        // morning (or night work agreed): back to work
        Paused c = CHORES.remove(v.getUUID());
        if (c != null && c.assigner() != null) {
            ServerPlayer p = level.getServer().getPlayerList().getPlayer(c.assigner());
            if (p == null) {
                CHORES.put(v.getUUID(), c); // whoever asked is not online: start when they are
            } else if (c.where() != null && !Travel.walk(v, c.where(), 0.6F, 8)) {
                CHORES.put(v.getUUID(), c); // first walk back to where the chore was given
            } else {
                v.getVillagerBrain().assignJob(c.chore(), p);
            }
        }
        Duties.Post post = POSTS.remove(v.getUUID());
        if (post != null && level.getGameTime() < post.until()) {
            Duties.guard(v, post.pos(), post.radius(), (int) Math.max(1, (post.until() - level.getGameTime()) / 1200), post.owner());
        }
    }

    private static final Map<UUID, net.minecraft.core.BlockPos> NIGHT_SPOT = new ConcurrentHashMap<>();

    /**
     * At night, a worker outside the village heads back: to its bed if it has one, else to its own random spot within
     * 10 blocks of its village centre (no clumping), else the nearest village. Once there, MCA's normal evening takes
     * over (bed, or wandering round the village).
     */
    static void headBack(VillagerEntityMCA v, ServerLevel level) {
        if (v.isSleeping() || Infirmary.resting(v) || v.getVillagerBrain().getMoveState() == net.conczin.mca.entity.ai.MoveState.FOLLOW) {
            return;
        }
        net.minecraft.core.BlockPos dest = null;
        double near;
        var home = v.getResidency().getHome();
        if (home.isPresent() && home.get().dimension().equals(level.dimension())) {
            dest = home.get().pos();
            near = 12; // MCA's bedtime finds the bed from here
        } else {
            near = 3;
            dest = NIGHT_SPOT.get(v.getUUID());
            if (dest == null) {
                dest = SafeSpot.square(v, level); // by the village bell, never the roof of whatever stands at its centre
                if (dest == null) {
                    return; // nowhere safe to go: it stays about here
                }
                NIGHT_SPOT.put(v.getUUID(), dest);
            }
        }
        if (dest.equals(ARRIVED.get(v.getUUID()))) {
            return; // already there tonight: free to wander
        }
        if (Travel.walk(v, dest, 0.65F, near)) {
            ARRIVED.put(v.getUUID(), dest);
        }
    }

    private static final Map<UUID, net.minecraft.core.BlockPos> ARRIVED = new ConcurrentHashMap<>();

    public static boolean forgetPost(VillagerEntityMCA v) {
        return POSTS.remove(v.getUUID()) != null;
    }

    public static boolean forgetChore(VillagerEntityMCA v) {
        WHERE.remove(v.getUUID());
        return CHORES.remove(v.getUUID()) != null;
    }

    /** Released by a player: forget the paused work they own (or all, for a village leader); returns what stays. */
    public static java.util.List<String> forgetFor(VillagerEntityMCA v, ServerPlayer asker) {
        java.util.List<String> kept = new java.util.ArrayList<>();
        Paused c = CHORES.get(v.getUUID());
        if (c != null) {
            if (Policy.manages(v, asker, c.assigner() == null ? null : c.assigner().toString())) {
                CHORES.remove(v.getUUID());
                WHERE.remove(v.getUUID());
            } else {
                kept.add("a chore for someone else (paused for the night)");
            }
        }
        Duties.Post p = POSTS.get(v.getUUID());
        if (p != null) {
            if (Policy.manages(v, asker, p.owner() == null ? null : p.owner().toString())) {
                POSTS.remove(v.getUUID());
            } else {
                kept.add("a guard post for someone else (paused for the night)");
            }
        }
        NIGHT_OK.remove(v.getUUID());
        return kept;
    }

    /** "Go about your day" etc.: forget paused work too. */
    public static void forget(VillagerEntityMCA v) {
        WHERE.remove(v.getUUID());
        CHORES.remove(v.getUUID());
        POSTS.remove(v.getUUID());
        NIGHT_OK.remove(v.getUUID());
    }

    /** World closed: forget per-villager state. */
    public static void reset() {
        CHORES.clear();
        POSTS.clear();
        NIGHT_OK.clear();
        WHERE.clear();
        NIGHT_SPOT.clear();
        ARRIVED.clear();
    }

    /** A villager died or was removed: forget its state. */
    public static void forgetVillager(java.util.UUID id) {
        CHORES.remove(id);
        POSTS.remove(id);
        NIGHT_OK.remove(id);
        WHERE.remove(id);
        NIGHT_SPOT.remove(id);
        ARRIVED.remove(id);
    }

    private Rest() {
    }
}
