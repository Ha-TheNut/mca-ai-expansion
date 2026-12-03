package com.mcaaiexpansion.ai;

import com.mcaaiexpansion.Config;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.ai.MoveState;
import net.conczin.mca.resources.Rank;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Guards (and archers) are the village's soldiers: following a player or guarding a spot for them is a favour that
 * lasts policy.guardFreeMinutes. After that the guard's personality decides (an AI "think"): carry on for free, ask
 * for payment, or go back to duty. A payment the guard really received from that player buys more time. Village
 * leaders (mayor/monarch) command guards for free.
 */
public final class Service {
    private static final class Job {
        final UUID player;
        final long start;
        long paidUntil;
        long lastAsk;

        Job(UUID player, long start) {
            this.player = player;
            this.start = start;
        }
    }

    private static final Map<UUID, Job> SERVING = new ConcurrentHashMap<>();

    /** A guard started helping a player (follow / guard_here). */
    public static void started(VillagerEntityMCA v, ServerPlayer p) {
        if (!v.isGuard() || leader(v, p)) {
            return;
        }
        Job j = SERVING.get(v.getUUID());
        if (j == null || !j.player.equals(p.getUUID())) {
            SERVING.put(v.getUUID(), new Job(p.getUUID(), v.level().getGameTime()));
        }
    }

    /** accept_payment: only for something really received from this player in the last 2 minutes; each emerald of worth buys up to 10 minutes. */
    public static String accept(VillagerEntityMCA v, ServerPlayer p, int minutes) {
        Payments.Paid r = Payments.peek(v, p.getUUID());
        long now = v.level().getGameTime();
        if (r == null) {
            return "refused: you have not received anything from " + p.getScoreboardName() + " just now; ask them to hand it to you first";
        }
        int most = (int) Math.max(1, Math.floor(r.worth() * Personalities.minutesPerEmerald(v)));
        if (minutes > most) {
            return "refused: " + r.what() + " is worth " + Worth.words(r.worth()) + ", which buys at most " + most + " minutes of your time; offer that or ask for more";
        }
        int least = Personalities.leastMinutes(r.worth(), Personalities.minutesPerEmerald(v));
        if (minutes < least) {
            return "refused: " + r.what() + " is worth " + Worth.words(r.worth()) + ", which should buy at least " + least
                    + " minutes of your time at the usual price (an emerald for about 10 minutes); give them that much";
        }
        Payments.take(v, r);
        Job j = SERVING.computeIfAbsent(v.getUUID(), k -> new Job(p.getUUID(), now));
        int m = Math.max(1, Math.min(240, minutes));
        j.paidUntil = Math.max(j.paidUntil, now) + m * 1200L;
        return "accepted " + r.what() + " as payment: you will help " + p.getScoreboardName() + " for another " + m + " minutes";
    }

    /** Paid with one click (Offers): more time for this player, no other checks needed. */
    public static String paid(VillagerEntityMCA v, ServerPlayer p, int minutes) {
        long now = v.level().getGameTime();
        Job j = SERVING.get(v.getUUID());
        if (j == null || !j.player.equals(p.getUUID())) {
            j = new Job(p.getUUID(), now);
            SERVING.put(v.getUUID(), j);
        }
        int m = Math.max(1, Math.min(240, minutes));
        j.paidUntil = Math.max(j.paidUntil, now) + m * 1200L;
        return "helping " + p.getScoreboardName() + " for another " + m + " minutes";
    }

    public static String status(VillagerEntityMCA v) {
        Job j = SERVING.get(v.getUUID());
        if (j == null) {
            return "";
        }
        long now = v.level().getGameTime();
        long free = Config.get(Config.POLICY_GUARD_FREE_MINUTES::get, 10) * 1200L;
        long left = Math.max(j.start + free, j.paidUntil) - now;
        return left > 0 ? "Helping a player away from your duties: about " + (left / 1200 + 1) + " minutes left of what was agreed."
                : "Helping a player away from your duties beyond what was agreed or paid for.";
    }

    static boolean leader(VillagerEntityMCA v, ServerPlayer p) {
        Rank rank = Relations.rank(v, p);
        return rank != null && rank.isAtLeast(Rank.MAYOR);
    }

    /** Every 100 ticks per guard (server thread). */
    public static void tick(VillagerEntityMCA v) {
        Job j = SERVING.get(v.getUUID());
        if (j == null) {
            return;
        }
        ServerLevel level = (ServerLevel) v.level();
        ServerPlayer p = level.getServer().getPlayerList().getPlayer(j.player);
        boolean following = v.getVillagerBrain().getMoveState() == MoveState.FOLLOW
                && v.getBrain().getMemory(net.conczin.mca.entity.ai.MemoryModuleTypeMCA.PLAYER_FOLLOWING).map(f -> f.getUUID().equals(j.player)).orElse(false);
        Duties.Post post = Duties.post(v);
        boolean guarding = post != null && j.player.equals(post.owner());
        long now = level.getGameTime();
        if (p == null || !following && !guarding) {
            if (now >= j.paidUntil) {
                SERVING.remove(v.getUUID()); // the favour is over (paid time not used up yet is kept: paying first, then "follow me")
            }
            return;
        }
        long free = Config.get(Config.POLICY_GUARD_FREE_MINUTES::get, 10) * 1200L;
        if (now < j.start + free || now < j.paidUntil || now - j.lastAsk < 3600) {
            return;
        }
        j.lastAsk = now;
        int minutes = (int) ((now - j.start) / 1200);
        Brain.event(p, v, "you have been away from your guard duty helping " + p.getScoreboardName() + " for " + minutes
                + " minutes, beyond what was agreed. Decide in character: if you are generous and like them a lot, carry on for free (say so briefly); "
                + "otherwise tell them your time costs and name a fair price with ask_payment (they pay with one click), or tell them you are needed "
                + "back on duty and go back with move_freely. If they hand you something instead, take it with accept_payment");
    }

    public static void forget(VillagerEntityMCA v) {
        SERVING.remove(v.getUUID());
    }

    public static void reset() {
        SERVING.clear();
    }

    public static void forgetVillager(UUID id) {
        SERVING.remove(id);
    }

    private Service() {
    }
}
