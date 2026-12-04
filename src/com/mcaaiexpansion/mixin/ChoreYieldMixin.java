package com.mcaaiexpansion.mixin;

import com.mcaaiexpansion.ai.Contracts;
import com.mcaaiexpansion.ai.WorkArea;
import net.conczin.mca.entity.ai.brain.tasks.chore.ChoppingTask;
import net.conczin.mca.entity.ai.brain.tasks.chore.FishingTask;
import net.conczin.mca.entity.ai.brain.tasks.chore.HarvestingTask;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** MCA's chores put logs, fish and crops straight into the villager's inventory: under paid work they are the hirer's. */
@Mixin(value = {ChoppingTask.class, HarvestingTask.class, FishingTask.class}, remap = false)
public abstract class ChoreYieldMixin {
    @Redirect(method = {"destroyTree", "harvestCrops", "tick"}, require = 0, remap = false,
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/SimpleContainer;addItem(Lnet/minecraft/world/item/ItemStack;)Lnet/minecraft/world/item/ItemStack;", remap = true))
    private ItemStack mcaai$yield(SimpleContainer inventory, ItemStack stack) {
        return Contracts.addYield(WorkArea.current(), inventory, stack);
    }
}
