package com.mcaaiexpansion.ai;

import com.mcaaiexpansion.Config;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.event.entity.living.LivingDropsEvent;
import net.neoforged.neoforge.event.level.BlockDropsEvent;

import java.util.Collection;
import java.util.Iterator;

/**
 * What a villager's own work produces goes into its inventory and is its own: crops a farmer harvests (vanilla's
 * farming that MCA uses, MCA chores, any mod crop), blocks it breaks, loot from mobs it kills. Whatever doesn't fit
 * is dropped as before. Players' drops are never taken.
 */
public final class Harvest {
    public static void onBlockDrops(BlockDropsEvent e) {
        if (e.getBreaker() instanceof VillagerEntityMCA v && Config.get(Config.WORK_KEEP_HARVEST::get, true)) {
            collect(v, e.getDrops());
        }
    }

    public static void onLivingDrops(LivingDropsEvent e) {
        if (e.getEntity() instanceof Player || !Config.get(Config.WORK_KEEP_LOOT::get, true)) {
            return;
        }
        if (e.getSource().getEntity() instanceof VillagerEntityMCA v && v.isAlive()) {
            collect(v, e.getDrops());
        }
    }

    private static void collect(VillagerEntityMCA v, Collection<ItemEntity> drops) {
        if (!v.isAlive() || v.isBaby()) {
            return;
        }
        for (Iterator<ItemEntity> it = drops.iterator(); it.hasNext(); ) {
            ItemEntity drop = it.next();
            int found = Personalities.choreFind(v, drop.getItem().getCount()); // greedy: finds less on unpaid chores
            if (found <= 0) {
                it.remove();
                continue;
            }
            if (found < drop.getItem().getCount()) {
                drop.setItem(drop.getItem().copyWithCount(found));
            }
            ItemStack before = drop.getItem().copy();
            ItemStack left = v.getInventory().addItem(drop.getItem().copy());
            Contracts.gathered(v, before, before.getCount() - left.getCount()); // paid work: the hirer's, not the villager's
            if (left.isEmpty()) {
                it.remove();
            } else {
                drop.setItem(left); // inventory full: the rest lies on the ground as before
            }
        }
    }

    private Harvest() {
    }
}
