package com.mcaaiexpansion.mixin;

import com.mcaaiexpansion.ai.Contracts;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.ai.brain.tasks.chore.HuntingTask;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** What a hired hunter picks up is the hirer's. */
@Mixin(value = HuntingTask.class, remap = false)
public abstract class HuntYieldMixin {
    @Redirect(method = "lambda$tick$5", require = 0, remap = false,
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/SimpleContainer;addItem(Lnet/minecraft/world/item/ItemStack;)Lnet/minecraft/world/item/ItemStack;", remap = true))
    private static ItemStack mcaai$yield(SimpleContainer inventory, ItemStack stack, VillagerEntityMCA villager, ItemEntity entity) {
        return Contracts.addYield(villager, inventory, stack);
    }

    /** MCA 7.8 picks loot up inside tick itself (no lambda). */
    @Redirect(method = "tick(Lnet/minecraft/server/level/ServerLevel;Lnet/conczin/mca/entity/VillagerEntityMCA;J)V", require = 0, remap = false,
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/SimpleContainer;addItem(Lnet/minecraft/world/item/ItemStack;)Lnet/minecraft/world/item/ItemStack;", remap = true))
    private ItemStack mcaai$yieldInTick(SimpleContainer inventory, ItemStack stack, net.minecraft.server.level.ServerLevel level, VillagerEntityMCA villager, long time) {
        return Contracts.addYield(villager, inventory, stack);
    }

    /** From MCA 7.8.2 the villager's inventory has its own type. */
    @Redirect(method = "tick(Lnet/minecraft/server/level/ServerLevel;Lnet/conczin/mca/entity/VillagerEntityMCA;J)V", require = 0, remap = false,
            at = @At(value = "INVOKE", target = "Lnet/conczin/mca/entity/UpdatableInventory;addItem(Lnet/minecraft/world/item/ItemStack;)Lnet/minecraft/world/item/ItemStack;", remap = true))
    private ItemStack mcaai$yieldInTickOwnType(net.conczin.mca.entity.UpdatableInventory inventory, ItemStack stack, net.minecraft.server.level.ServerLevel level, VillagerEntityMCA villager, long time) {
        return Contracts.addYield(villager, inventory, stack);
    }
}
