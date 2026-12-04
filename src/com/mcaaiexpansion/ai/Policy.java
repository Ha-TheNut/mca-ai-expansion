package com.mcaaiexpansion.ai;

import com.mcaaiexpansion.Config;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.resources.Rank;
import net.minecraft.server.level.ServerPlayer;

/**
 * Hard limits on what a villager does for whom. The AI decides whether the villager wants to do something; this decides
 * whether it is allowed at all, so a player cannot talk a villager past it. Returns null when allowed, else the reason
 * (given back to the AI as "refused: ..." so the villager can say no in character).
 */
public final class Policy {
    public enum Order {
        FOLLOW, SMALL, ARMOR, WORK
    }

    public static String check(Order order, VillagerEntityMCA v, ServerPlayer asker) {
        return evaluate(order, v, asker, true);
    }

    /** record = this is a real order (remember the yes for the promise rule); false = only asking, for the prompt. */
    private static String evaluate(Order order, VillagerEntityMCA v, ServerPlayer asker, boolean record) {
        Rank rank = Relations.rank(v, asker);
        boolean mayor = rank != null && rank.isAtLeast(Rank.MAYOR) && Config.get(Config.POLICY_MAYOR_OVERRIDES::get, true);
        if (rank == Rank.OUTLAW && Config.get(Config.POLICY_OUTLAWS_REFUSED::get, true)) {
            return asker.getScoreboardName() + " is an outlaw of your village; you take no orders from them";
        }
        if (mayor) {
            return null;
        }
        if (Relations.mood(v) <= Config.get(Config.POLICY_SULK_MOOD::get, -12)) {
            return "you are far too upset to do anything for anyone right now";
        }
        if (Relations.family(v, asker) != null && order != Order.ARMOR) {
            return null; // family will always walk with you
        }
        if ("mercenary".equals(Tools.job(v))) {
            return null; // a hired sellsword (MCA's hire): paid to follow, work and gear up, hearts or not
        }
        if (!Config.get(Config.POLICY_HEARTS_GATE::get, false)) {
            return null; // the villager's own judgement decides (prompt: closeness, personality, mood)
        }
        int need = switch (order) {
            case FOLLOW -> Config.get(Config.POLICY_FOLLOW_HEARTS::get, 10);
            case SMALL -> Config.get(Config.POLICY_SMALL_ORDER_HEARTS::get, -10);
            case ARMOR -> Config.get(Config.POLICY_ARMOR_HEARTS::get, 30);
            case WORK -> Config.get(Config.POLICY_WORK_HEARTS::get, 50);
        };
        int have = Relations.hearts(v, asker);
        String key = v.getUUID() + "/" + asker.getUUID();
        long now = v.level().getGameTime();
        if (have < need) {
            // a promise is kept: having agreed to follow or work for them in the last 20 minutes, a small dip in hearts
            // (MCA's own mood and fatigue rules move them) does not make the villager back out halfway through
            Long agreed = AGREED.get(key);
            if ((order == Order.WORK || order == Order.FOLLOW) && agreed != null && now - agreed < COMMIT_TICKS && have >= need - COMMIT_SLACK) {
                return null;
            }
            return "you do not trust " + asker.getScoreboardName() + " enough for that (" + have + " hearts, need " + need + ")";
        }
        if (record && (order == Order.WORK || order == Order.FOLLOW)) {
            AGREED.put(key, now);
        }
        return null;
    }

    private static final long COMMIT_TICKS = 24000; // 20 minutes
    private static final int COMMIT_SLACK = 5;
    private static final java.util.Map<String, Long> AGREED = new java.util.concurrent.ConcurrentHashMap<>();

    /** For the prompt: what this villager will and will not do for the player right now, so it can say so straight away. */
    public static String willingness(VillagerEntityMCA v, ServerPlayer p) {
        if (!Config.get(Config.POLICY_HEARTS_GATE::get, false)) {
            return "";
        }
        String follow = evaluate(Order.FOLLOW, v, p, false) == null ? "yes" : "no";
        String work = evaluate(Order.WORK, v, p, false) == null ? "yes" : "no";
        String armor = evaluate(Order.ARMOR, v, p, false) == null ? "yes" : "no";
        return "What you are willing to do for " + p.getScoreboardName() + " right now: follow them " + follow + "; work for them (building, chores, guarding) " + work
                + "; wear armour they give " + armor + ". If they ask for something that is a no, or a plan that leads to it (\"come with me, I want you to build\"), "
                + "say so at the start in your own words instead of going along and refusing later.";
    }

    public static void reset() {
        AGREED.clear();
    }

    private static final java.util.Set<String> GENTLE = java.util.Set.of("peaceful", "sensitive", "anxious", "introverted", "friendly", "flirty", "upbeat");

    /**
     * May this villager attack target? asker = the player who asked (or set the standing order); selfDefence = the target
     * just hurt this villager.
     */
    public static String attack(VillagerEntityMCA v, ServerPlayer asker, net.minecraft.world.entity.Entity target, boolean selfDefence) {
        if (v.isBaby()) {
            return "you are a child and do not fight";
        }
        if (target == v) {
            return "you will not hurt yourself";
        }
        Rank rank = asker == null ? null : Relations.rank(v, asker);
        boolean mayor = rank != null && rank.isAtLeast(Rank.MAYOR) && Config.get(Config.POLICY_MAYOR_OVERRIDES::get, true);
        int askerHearts = asker == null ? 0 : Relations.hearts(v, asker);
        int loyal = Config.get(Config.POLICY_LOYAL_HEARTS::get, 75);
        String calm = Personalities.peaceful(v, target, selfDefence, mayor || (asker != null && askerHearts >= loyal));
        if (calm != null) {
            return calm;
        }
        if (target instanceof ServerPlayer p) {
            if (!Config.get(Config.POLICY_ATTACK_PLAYERS::get, true)) {
                return "you never attack players";
            }
            if (p.isCreative() || p.isSpectator()) {
                return "you cannot fight " + p.getScoreboardName();
            }
            int theirHearts = Relations.hearts(v, p);
            boolean family = Relations.family(v, p) != null;
            if (selfDefence) {
                return family && theirHearts > Config.get(Config.POLICY_HATE_HEARTS::get, -50) ? "you would never hit your own family back" : null;
            }
            if (asker != null && asker == p) {
                return "you will not attack the person you are talking to just because they say so";
            }
            if (theirHearts <= Config.get(Config.POLICY_HATE_HEARTS::get, -50) && !GENTLE.contains(Relations.personality(v))) {
                return null; // pure hatred, and the temper for it
            }
            if (asker != null && asker != p && (!Config.get(Config.POLICY_ORDERED_PLAYER_ATTACKS::get, false) || !p.server.isPvpAllowed())) {
                return "you will not attack " + p.getScoreboardName() + " just because someone else wants it (not done here)";
            }
            if (asker != null && !family && (askerHearts >= loyal || mayor) && theirHearts < askerHearts) {
                return null; // loyal to the asker over the target
            }
            return "you will not attack " + p.getScoreboardName() + (family ? ", they are family" : "");
        }
        if (target instanceof VillagerEntityMCA other) {
            if (selfDefence) {
                return null;
            }
            boolean sameVillage = Relations.home(v).isPresent() && Relations.home(other).isPresent()
                    && Relations.home(v).get().getId() == Relations.home(other).get().getId();
            if (sameVillage && !mayor) {
                return other.getName().getString() + " is from your own village";
            }
            if (asker != null && (askerHearts >= loyal || mayor)) {
                return null;
            }
            return "you will not attack " + other.getName().getString();
        }
        if (selfDefence) {
            return null;
        }
        if (target instanceof net.minecraft.world.entity.OwnableEntity pet && pet.getOwnerUUID() != null
                && (asker == null || !pet.getOwnerUUID().equals(asker.getUUID()))) {
            return "that animal belongs to someone; you will not hurt it";
        }
        if (target instanceof net.minecraft.world.entity.animal.IronGolem && !mayor) {
            return "the iron golem protects the village; you will not attack it";
        }
        if (asker == null || mayor || askerHearts >= Config.get(Config.POLICY_FIGHT_MOBS_HEARTS::get, 0)) {
            return null;
        }
        return "you do not trust " + asker.getScoreboardName() + " enough to fight for them";
    }

    /** Patrol route changes: enough hearts (work order) OR a high enough rank in the guard's village. */
    /**
     * Handing over the villager's own things worth this many emeralds for nothing: enough trust (scaled by worth, more
     * for the greedy), or enough standing in the village (scaled by worth), or a mayor/monarch. Null = allowed.
     */
    public static String share(VillagerEntityMCA v, ServerPlayer asker, double worth) {
        Rank rank = Relations.rank(v, asker);
        if (rank != null && rank.isAtLeast(Rank.MAYOR) && Config.get(Config.POLICY_MAYOR_OVERRIDES::get, true)) {
            return null;
        }
        Rank need = rankFor(worth);
        if (rank != null && rank != Rank.OUTLAW && need != null && rank.isAtLeast(need)) {
            return null;
        }
        int have = Relations.hearts(v, asker);
        int needHearts = heartsFor(v, worth);
        if (have >= needHearts) {
            return null;
        }
        return "it is yours, worth " + Worth.words(worth) + ", and " + asker.getScoreboardName() + " is not close enough to you to get it for nothing ("
                + have + " hearts, need " + needHearts + (need == null ? "" : ", or the rank of " + need.name().toLowerCase(java.util.Locale.ROOT) + " in your village")
                + "); they can hand you something in exchange first (then give_item with in_exchange), or buy from your trade menu";
    }

    /** Village rank whose word is enough for something this valuable (null = only mayors and monarchs). */
    static Rank rankFor(double worth) {
        java.util.List<? extends Double> t = Config.get(Config.POLICY_SHARE_RANK_WORTH::get, java.util.List.of(0.5, 4.0, 16.0));
        Rank[] ranks = {Rank.PEASANT, Rank.MERCHANT, Rank.NOBLE};
        for (int i = 0; i < ranks.length && i < t.size(); i++) {
            if (worth <= t.get(i)) {
                return ranks[i];
            }
        }
        return null;
    }

    static int heartsFor(VillagerEntityMCA v, double worth) {
        double need = Config.get(Config.POLICY_SHARE_HEARTS::get, 5) + Config.get(Config.POLICY_SHARE_PER_EMERALD::get, 4.0) * worth;
        if ("greedy".equals(Relations.personality(v))) {
            need *= 1.5;
        }
        return (int) Math.ceil(Math.min(100, need));
    }

    /** Least worth a payment must have for a barter of this worth. */
    public static double fairPayment(VillagerEntityMCA v, double worth) {
        double ratio = Config.get(Config.POLICY_EXCHANGE_RATIO::get, 0.5);
        if ("greedy".equals(Relations.personality(v))) {
            ratio = Math.max(ratio, 1.0);
        }
        return worth * ratio;
    }

    public static String patrol(VillagerEntityMCA v, ServerPlayer asker) {
        Rank rank = Relations.rank(v, asker);
        Rank need;
        try {
            need = Rank.valueOf(Config.get(Config.POLICY_PATROL_RANK::get, "noble").trim().toUpperCase(java.util.Locale.ROOT));
        } catch (Exception e) {
            need = Rank.NOBLE;
        }
        if (rank != null && rank != Rank.OUTLAW && rank.isAtLeast(need)) {
            return null;
        }
        String no = check(Order.WORK, v, asker); // outlaws, sulking, the basic work limit
        if (no != null) {
            return no;
        }
        int have = Relations.hearts(v, asker);
        int needHearts = Config.get(Config.POLICY_PATROL_HEARTS::get, 75);
        if (have < needHearts) {
            return "you only take patrol orders from village leaders or people you trust deeply (" + have + " hearts, need " + needHearts + ")";
        }
        return null;
    }

    /** The asker set this up (owner), or leads the villager's village (mayor/monarch). Null owner = nobody's in particular. */
    public static boolean manages(VillagerEntityMCA v, ServerPlayer asker, String owner) {
        if (owner == null || owner.isEmpty() || owner.equals(asker.getUUID().toString())) {
            return true;
        }
        Rank rank = Relations.rank(v, asker);
        return rank != null && rank.isAtLeast(Rank.MAYOR) && Config.get(Config.POLICY_MAYOR_OVERRIDES::get, true);
    }

    public static boolean outlaw(VillagerEntityMCA v, ServerPlayer asker) {
        return Relations.rank(v, asker) == Rank.OUTLAW && Config.get(Config.POLICY_OUTLAWS_REFUSED::get, true);
    }

    private Policy() {
    }
}
