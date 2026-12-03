package com.mcaaiexpansion.mixin;

import net.conczin.mca.entity.VillagerEntityMCA;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

// MCA's own eating, started with food we chose (it would otherwise take the first food it finds, even something held for a player).
@Mixin(value = VillagerEntityMCA.class, remap = false)
public interface VillagerFoodInvoker {
    @Invoker(value = "startRecoveryFoodUse", remap = false)
    boolean mcaai$startFood(FoodProperties food, boolean fromInventory, ItemStack previousMainHand);
}
