package com.mcaaiexpansion.fabric.mixin;

import com.mcaaiexpansion.fabric.LootCapture;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** Each item a captured death drops: the villager takes what fits, the rest drops (an empty stack drops nothing). */
@Mixin(Entity.class)
public abstract class SpawnAtLocationMixin {
    @ModifyVariable(method = "spawnAtLocation(Lnet/minecraft/world/item/ItemStack;F)Lnet/minecraft/world/entity/item/ItemEntity;",
            at = @At("HEAD"), argsOnly = true)
    private ItemStack mcaai$keepLoot(ItemStack stack) {
        return LootCapture.take((Entity) (Object) this, stack);
    }
}
