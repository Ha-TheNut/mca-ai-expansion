package com.mcaaiexpansion.fabric;

import com.mcaaiexpansion.ai.Harvest;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;

/** The mob whose death loot is being dropped right now (server thread only) and the villager that killed it. */
public final class LootCapture {
    private static LivingEntity dying;
    private static VillagerEntityMCA keeper;

    public static void start(LivingEntity dead, VillagerEntityMCA v) {
        dying = dead;
        keeper = v;
    }

    public static void end(LivingEntity dead) {
        if (dying == dead) {
            dying = null;
            keeper = null;
        }
    }

    public static ItemStack take(Entity dropper, ItemStack stack) {
        if (dropper != dying || keeper == null || stack.isEmpty() || dropper.level().isClientSide()) {
            return stack;
        }
        return Harvest.keep(keeper, stack);
    }

    private LootCapture() {
    }
}
