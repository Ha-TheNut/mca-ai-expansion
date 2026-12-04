package com.mcaaiexpansion.forge.mixin;

import com.mcaaiexpansion.ai.Harvest;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.util.ArrayList;
import java.util.List;

/** Forge 1.20.1 has no BlockDropsEvent (NeoForge does): what a villager breaks goes into its inventory (Harvest). */
@Mixin(Block.class)
public abstract class BlockDropsMixin {
    @Redirect(method = "dropResources(Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/entity/BlockEntity;Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/item/ItemStack;Z)V", // Forge adds a dropXp flag; the 6-argument form calls this one
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/block/Block;getDrops(Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/entity/BlockEntity;Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/item/ItemStack;)Ljava/util/List;"))
    private static List<ItemStack> mcaai$keepHarvest(BlockState state, ServerLevel level, BlockPos pos, BlockEntity be, Entity breaker, ItemStack tool) {
        List<ItemStack> drops = Block.getDrops(state, level, pos, be, breaker, tool);
        var v = Harvest.blockKeeper(breaker);
        if (v == null || drops.isEmpty()) {
            return drops;
        }
        List<ItemStack> left = new ArrayList<>();
        for (ItemStack s : drops) {
            ItemStack rest = Harvest.keep(v, s);
            if (!rest.isEmpty()) {
                left.add(rest); // inventory full: the rest drops as before
            }
        }
        return left;
    }
}
