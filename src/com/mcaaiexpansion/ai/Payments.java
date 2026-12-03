package com.mcaaiexpansion.ai;

import net.conczin.mca.entity.VillagerEntityMCA;
import net.minecraft.world.item.ItemStack;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * What a villager really received from a player just now (an accepted gift, or a drop it picked up), with its worth,
 * so payments and barters are checked server-side: the AI can't claim it was paid when it wasn't. One record per
 * villager, valid for 2 minutes, used up by the deal it pays for.
 */
public final class Payments {
    private static final long VALID_TICKS = 2400;

    public record Paid(UUID player, long time, String what, double worth) {
    }

    private static final Map<UUID, Paid> RECEIVED = new ConcurrentHashMap<>();

    public static void received(VillagerEntityMCA v, UUID from, ItemStack stack, int count) {
        if (count <= 0) {
            return;
        }
        RECEIVED.put(v.getUUID(), new Paid(from, v.level().getGameTime(), count + " " + stack.getHoverName().getString(), Worth.of(v, stack, count)));
        try {
            Quests.received(v, from, stack, count); // what they were asked to bring
        } catch (Throwable t) {
            com.mcaaiexpansion.McaAiExpansion.LOG.debug("Quest check failed", t);
        }
    }

    /** What the villager received from this player within the last 2 minutes, or null. Does not use it up. */
    public static Paid peek(VillagerEntityMCA v, UUID player) {
        Paid r = RECEIVED.get(v.getUUID());
        if (r == null || !r.player().equals(player) || v.level().getGameTime() - r.time() > VALID_TICKS) {
            return null;
        }
        return r;
    }

    /** Uses the payment up. */
    public static void take(VillagerEntityMCA v, Paid p) {
        RECEIVED.remove(v.getUUID(), p);
    }

    public static void reset() {
        RECEIVED.clear();
    }

    public static void forgetVillager(UUID id) {
        RECEIVED.remove(id);
    }

    private Payments() {
    }
}
