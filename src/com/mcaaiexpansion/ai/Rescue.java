package com.mcaaiexpansion.ai;

import com.mcaaiexpansion.Config;
import com.mcaaiexpansion.McaAiExpansion;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.ai.MoveState;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The only way a stuck villager is ever teleported (config rescueTeleports, on by default). Rare and safe, even if
 * someone sees it: only a villager certainly closed in with no way out, for three minutes on end, at most once a
 * Minecraft day, and only to a fully checked safe place (SafeSpot). No safe place: it is not moved.
 */
public final class Rescue {
    private static final long CHECK = 600;       // ticks between looks at one villager
    private static final long CLOSED_FOR = 3600; // ticks it has to be closed in, at every look
    private static final long GAP = 2400;        // longer than this between looks: start counting again
    private static final long AGAIN = 24000;     // ticks between two rescues of one villager

    private static final class State {
        long checked = Long.MIN_VALUE / 2, since = -1, rescued = Long.MIN_VALUE / 2;
        boolean out; // at the last look it could get out
        String said; // the last "not moved" reason logged: the same one is not logged again until it changes or it is moved
    }

    /** Farthest a villager may be teleported (config homeMaxBlocks, 0 = no limit). */
    public static int maxBlocks() {
        return Config.get(Config.LIFE_HOME_MAX_BLOCKS::get, 500);
    }

    private static final Map<UUID, State> STATES = new ConcurrentHashMap<>();
    private static final Map<UUID, String> WATCHED = new ConcurrentHashMap<>(); // found no way somewhere: looked at until it can get out

    public static boolean enabled() {
        return Config.get(Config.LIFE_RESCUE_TELEPORTS::get, true);
    }

    /** It seems stuck (call as often as you like while it does). True if it was moved just now. */
    public static boolean stuck(VillagerEntityMCA v, String why) {
        return stuck(v, why, CLOSED_FOR);
    }

    /** As stuck, for a caller that has watched it get nowhere for far longer already (a night, days): no more waiting. */
    public static boolean stuckLong(VillagerEntityMCA v, String why) {
        return stuck(v, why, 0);
    }

    private static boolean stuck(VillagerEntityMCA v, String why, long closedFor) {
        if (!enabled() || !(v.level() instanceof ServerLevel level)) {
            return false;
        }
        long now = level.getGameTime();
        State s = STATES.computeIfAbsent(v.getUUID(), k -> new State());
        if (now - s.checked < CHECK || now - s.rescued < AGAIN) {
            return false;
        }
        if (now - s.checked > GAP) {
            s.since = -1;
        }
        s.checked = now;
        s.out = false;
        if (!may(v)) {
            s.since = -1;
            return false;
        }
        if (!Pocket.closed(level, v.blockPosition())) {
            s.since = -1;
            s.out = true;
            s.said = null;
            return false;
        }
        if (s.since < 0) {
            s.since = now;
        }
        return now - s.since >= closedFor && move(v, level, s, now, why);
    }

    /**
     * It found no way to somewhere: keep an eye on it (one failed walk may mean nothing; being closed in for three
     * minutes does). Claude was stuck on a castle wall for over 20 minutes, with too few failed walks to count, and fell.
     */
    public static void watch(VillagerEntityMCA v) {
        if (enabled()) {
            WATCHED.putIfAbsent(v.getUUID(), "found no way to anywhere");
        }
    }

    /** Every 200 ticks per villager. */
    public static void tick(VillagerEntityMCA v) {
        String why = WATCHED.get(v.getUUID());
        if (why == null) {
            return;
        }
        if (!enabled() || stuck(v, why)) {
            WATCHED.remove(v.getUUID());
            return;
        }
        State s = STATES.get(v.getUUID());
        if (s != null && s.out) {
            WATCHED.remove(v.getUUID());
        }
    }

    /** It could not walk home for a long time (it need not be closed in: a sea may be in the way). True if moved. */
    public static boolean home(VillagerEntityMCA v) {
        if (!enabled() || !(v.level() instanceof ServerLevel level)) {
            return false;
        }
        long now = level.getGameTime();
        State s = STATES.computeIfAbsent(v.getUUID(), k -> new State());
        if (now - s.checked < CHECK || now - s.rescued < AGAIN) {
            return false;
        }
        s.checked = now;
        return may(v) && move(v, level, s, now, "could not walk home");
    }

    private static void once(State s, String key, String msg, VillagerEntityMCA v, BlockPos from, String why) {
        if (!key.equals(s.said)) {
            s.said = key;
            McaAiExpansion.LOG.info(msg, v.getName().getString(), from.toShortString(), why);
        }
    }

    /** Never while asleep, riding, in the air, in a fight, kept somewhere by a player, or talking with one. */
    private static boolean may(VillagerEntityMCA v) {
        MoveState ms = v.getVillagerBrain().getMoveState();
        if (!v.isAlive() || v.isSleeping() || v.isPassenger() || !v.onGround() && !v.isInWater() || Combat.fighting(v)
                || ms == MoveState.FOLLOW || ms == MoveState.STAY || com.mcaaiexpansion.build.Builds.onScaffold(v)) {
            return false;
        }
        for (var p : v.level().players()) {
            if (p instanceof ServerPlayer sp && (MenuTalk.talking(sp, v) || ChatRouting.talkingWith(sp, v))) {
                return false;
            }
        }
        return true;
    }

    private static boolean move(VillagerEntityMCA v, ServerLevel level, State s, long now, String why) {
        BlockPos from = v.blockPosition();
        BlockPos to = SafeSpot.refuge(v, level);
        if (to == null) {
            once(s, "none", "[rescue] {} at {} ({}): no safe place found, not moved (not logged again while this lasts)", v, from, why);
            return false;
        }
        int max = maxBlocks();
        if (max > 0 && to.distSqr(from) > (double) max * max) {
            once(s, "far", "[rescue] {} at {} ({}): its safe place is over " + max + " blocks away (moved away from home?), not moved", v, from, why);
            return false;
        }
        v.getNavigation().stop();
        v.setDeltaMovement(0, 0, 0);
        v.fallDistance = 0;
        v.teleportTo(to.getX() + 0.5, to.getY(), to.getZ() + 0.5);
        Travel.forget(v);
        s.rescued = now;
        s.since = -1;
        s.said = null;
        McaAiExpansion.LOG.info("[rescue] {} moved from {} to the safe place at {} ({})", v.getName().getString(), from.toShortString(), to.toShortString(), why);
        return true;
    }

    public static void forgetVillager(UUID id) {
        STATES.remove(id);
        WATCHED.remove(id);
    }

    public static void reset() {
        STATES.clear();
        WATCHED.clear();
    }

    private Rescue() {
    }
}
