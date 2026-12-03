package com.mcaaiexpansion.ai;

import com.mcaaiexpansion.Config;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;

import java.util.Collection;
import java.util.Iterator;

/**
 * What a villager's own work produces goes into its inventory and is its own: crops a farmer harvests (vanilla's
 * farming that MCA uses, MCA chores, any mod crop), blocks it breaks, loot from mobs it kills. Whatever doesn't fit
 * is dropped as before. Players' drops are never taken.
 */
public final class Harvest {
    /** The villager that keeps what this block break drops, or null (NeoForge: BlockDropsEvent; Fabric: a mixin). */
    public static VillagerEntityMCA blockKeeper(Entity breaker) {
        return breaker instanceof VillagerEntityMCA v && Config.get(Config.WORK_KEEP_HARVEST::get, true) && v.isAlive() && !v.isBaby() ? v : null;
    }

    /** The villager that keeps the loot of this death, or null. */
    public static VillagerEntityMCA lootKeeper(LivingEntity dead, DamageSource source) {
        if (dead instanceof Player || !Config.get(Config.WORK_KEEP_LOOT::get, true)) {
            return null;
        }
        return source.getEntity() instanceof VillagerEntityMCA v && v.isAlive() && !v.isBaby() ? v : null;
    }

    /** A dropped item entity list (NeoForge's events): what the villager keeps is taken out, the rest stays. */
    public static void collect(VillagerEntityMCA v, Collection<ItemEntity> drops) {
        for (Iterator<ItemEntity> it = drops.iterator(); it.hasNext(); ) {
            ItemEntity drop = it.next();
            ItemStack left = keep(v, drop.getItem());
            if (left.isEmpty()) {
                it.remove();
            } else {
                drop.setItem(left); // inventory full: the rest lies on the ground as before
            }
        }
    }

    /** One drop: into the villager's inventory; returns what is still to be dropped (empty if nothing). */
    public static ItemStack keep(VillagerEntityMCA v, ItemStack stack) {
        if (stack.isEmpty()) {
            return stack;
        }
        int found = Personalities.choreFind(v, stack.getCount()); // greedy: finds less on unpaid chores
        if (found <= 0) {
            return ItemStack.EMPTY;
        }
        ItemStack s = found < stack.getCount() ? stack.copyWithCount(found) : stack.copy();
        ItemStack left = v.getInventory().addItem(s.copy());
        Contracts.gathered(v, s, s.getCount() - left.getCount()); // paid work: the hirer's, not the villager's
        return left;
    }

    private Harvest() {
    }
}
