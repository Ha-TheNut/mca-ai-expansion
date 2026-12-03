package com.mcaaiexpansion.ai;

import net.conczin.mca.entity.VillagerEntityMCA;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.item.ItemStack;

/**
 * What MCA's personalities mean in play. MCA itself only applies Sensitive (losses x2) in code and uses the others for
 * its scripted buttons and gift likes; its tooltips ("finds less on chores", "slow, always") are made true here, and
 * the AI gets a short description instead of a bare word.
 */
public final class Personalities {
    private static final java.util.Random RANDOM = new java.util.Random();

    public static String of(VillagerEntityMCA v) {
        return Relations.personality(v);
    }

    public static boolean is(VillagerEntityMCA v, String p) {
        return p.equals(of(v));
    }

    /** For the prompt: what the personality means for this villager. */
    public static String describe(VillagerEntityMCA v) {
        return switch (of(v)) {
            case "friendly" -> "friendly: you tend to warm to people easily and like to help";
            case "flirty" -> "flirty: charming and teasing with people you like (within this server's romance rules)";
            case "playful" -> "playful: you enjoy games, fun and a bit of teasing";
            case "upbeat" -> "upbeat: generally cheerful, you enjoy a good joke";
            case "sensitive" -> "sensitive: unkind words sting you more than most";
            case "greedy" -> "greedy: you love valuable things and a good deal; you charge more for your work, hate giving things away, and find less when doing chores";
            case "odd" -> "odd: a little quirky, with the odd strange idea; uneasy when people get too close";
            case "relaxed" -> "relaxed: easy-going, you rarely hurry and you enjoy your food";
            case "crabby" -> "crabby: a bit grumpy underneath and hard to win over";
            case "introverted" -> "introverted: on the quiet side; long chats and many requests tire you";
            case "extroverted" -> "extroverted: you enjoy company and a good chat; people give you energy";
            case "anxious" -> "anxious: easily worried; the dark, monsters and fights frighten you";
            case "gloomy" -> "gloomy: underneath, you tend to expect things to go wrong";
            case "peaceful" -> "peaceful: you avoid conflict; you defend yourself and help against monsters, but do not attack others unless someone you are utterly loyal to needs it";
            default -> of(v);
        };
    }

    /** A builder's fixed price in emeralds for a design of this many blocks: 6 to 32 by size, greedy villagers 20% more (still at most 32). */
    public static int buildPrice(VillagerEntityMCA v, int blocks) {
        double base = 6 + 26 * Math.sqrt(Math.min(Math.max(0, blocks), 5000) / 5000.0);
        if (is(v, "greedy")) {
            base *= 1.2;
        }
        return (int) Math.max(6, Math.min(32, Math.round(base)));
    }

    /** Minutes of paid work or guarding one emerald's worth buys: greedy villagers charge 20% more. */
    /** Guarding or following: the usual price is an emerald for 10 minutes (greedy ones want a little more). */
    public static double minutesPerEmerald(VillagerEntityMCA v) {
        return is(v, "greedy") ? 10.0 / 1.2 : 10.0;
    }

    /** Paid work (chopping, farming, fishing, hunting, mining): the usual price is an emerald for 20 minutes. */
    public static double workMinutesPerEmerald(VillagerEntityMCA v) {
        return 2 * minutesPerEmerald(v);
    }

    /** The least time a payment of that worth must buy: villagers may haggle a little, not charge double. */
    public static int leastMinutes(double worth, double minutesPerEmerald) {
        return (int) Math.max(1, Math.floor(worth * minutesPerEmerald * 0.75));
    }

    /** Greedy: "finds less on chores" - about 15% of what an unpaid chore turns up is never found. Paid work is exempt. */
    public static int choreFind(VillagerEntityMCA v, int count) {
        if (!is(v, "greedy") || !WorkArea.choreRunning(v) || Contracts.working(v) != null) {
            return count;
        }
        int kept = 0;
        for (int i = 0; i < count; i++) {
            if (RANDOM.nextDouble() >= 0.15) {
                kept++;
            }
        }
        return kept;
    }

    /** Relaxed: chores run at three quarters speed (every fourth chore tick is skipped). */
    public static boolean skipChoreTick(VillagerEntityMCA v) {
        return is(v, "relaxed") && v.tickCount % 4 == 0;
    }

    /** Relaxed: building takes a third longer per block. */
    public static int buildTicks(VillagerEntityMCA v, int ticks) {
        return is(v, "relaxed") ? (int) Math.ceil(ticks * 4 / 3.0) : ticks;
    }

    /** Relaxed: food gifts please them half as much again (at least 1 heart more). */
    public static int giftBonus(VillagerEntityMCA v, ItemStack gift, int value) {
        if (value <= 0 || !is(v, "relaxed") || !gift.has(DataComponents.FOOD)) {
            return 0;
        }
        return Math.max(1, Math.round(value * 0.5f));
    }

    /** Anxious: night work needs 25 hearts more. */
    public static int nightWorkHearts(VillagerEntityMCA v, int need) {
        return is(v, "anxious") ? need + 25 : need;
    }

    /**
     * Below what share of their health a villager runs from a fight: 0 = never, they fight on to the end. Guards and
     * archers are trained and hold on longer (40% lower).
     */
    public static float fleeAt(VillagerEntityMCA v) {
        float f = switch (of(v)) {
            case "anxious" -> 0.5F;
            case "sensitive", "peaceful" -> 0.4F;
            case "gloomy", "introverted" -> 0.3F;
            case "extroverted", "upbeat" -> 0.15F;
            case "crabby" -> 0F; // too stubborn to back down
            default -> 0.25F; // relaxed, friendly, flirty, playful, odd, greedy
        };
        return v.isGuard() ? f * 0.6F : f;
    }

    /** Hurt badly enough, for their personality, to break off a fight and run. */
    public static boolean fleesFight(VillagerEntityMCA v) {
        float at = fleeAt(v);
        return at > 0 && v.getHealth() < v.getMaxHealth() * at;
    }

    /** Healed enough after running to go back into a fight. */
    public static boolean recovered(VillagerEntityMCA v) {
        return v.getHealth() >= v.getMaxHealth() * Math.min(1F, fleeAt(v) + 0.3F);
    }

    /** Peaceful: asked to attack something that is not a monster, only for someone they are utterly loyal to. Null = fine. */
    public static String peaceful(VillagerEntityMCA v, Entity target, boolean selfDefence, boolean loyalOrMayor) {
        if (!is(v, "peaceful") || selfDefence || target instanceof Enemy || loyalOrMayor) {
            return null;
        }
        return "you are peaceful: you defend yourself and help against monsters, but you do not attack others on request";
    }

    /** Friendly gain hearts from talk a quarter faster, crabby a quarter slower (random rounding keeps the average). */
    public static int talkGain(VillagerEntityMCA v, int amount) {
        double f = switch (of(v)) {
            case "friendly" -> 1.25;
            case "crabby" -> 0.75;
            default -> 1.0;
        };
        return scale(amount, f);
    }

    /**
     * MCA's personality hints, made real in conversation: extra hearts when a moment that already pleased the villager is
     * just what it loves (+1, or +2 if it pleased them more than a little). Odd villagers dislike people being too forward.
     */
    public static int talkBonus(VillagerEntityMCA v, net.minecraft.server.level.ServerPlayer p, String kind, int amount) {
        int big = amount >= 2 ? 2 : 1;
        return switch (of(v)) {
            case "upbeat" -> kind.equals("joke") ? big : 0;
            case "playful" -> kind.equals("play") ? big : 0;
            case "relaxed" -> kind.equals("food") ? big : 0;
            case "extroverted" -> kind.equals("chat") ? 1 : 0;
            case "flirty" -> (kind.equals("flirt") || kind.equals("compliment")) && mayFlirt(v, p) ? big : 0;
            case "odd" -> kind.equals("flirt") ? -1 : 0;
            default -> 0;
        };
    }

    private static boolean mayFlirt(VillagerEntityMCA v, net.minecraft.server.level.ServerPlayer p) {
        return com.mcaaiexpansion.Config.get(com.mcaaiexpansion.Config.POLICY_ROMANCE::get, false) && !v.isBaby()
                && v.getAgeState() == net.conczin.mca.entity.ai.relationship.AgeState.ADULT
                && !net.conczin.mca.entity.ai.Relationship.IS_RELATIVE.test(v, p);
    }

    /** Introverts run out of patience a third faster, extroverts a third slower. */
    public static int fatigue(VillagerEntityMCA v, int requests) {
        double f = switch (of(v)) {
            case "introverted" -> 4 / 3.0;
            case "extroverted" -> 2 / 3.0;
            default -> 1.0;
        };
        return scale(requests, f);
    }

    private static int scale(int amount, double f) {
        if (f == 1.0 || amount == 0) {
            return amount;
        }
        double x = amount * f;
        int whole = (int) Math.floor(x);
        return whole + (RANDOM.nextDouble() < x - whole ? 1 : 0);
    }

    private Personalities() {
    }
}
