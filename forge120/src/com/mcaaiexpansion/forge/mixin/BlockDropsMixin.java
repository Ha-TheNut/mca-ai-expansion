package com.mcaaiexpansion.forge.mixin;

import com.mcaaiexpansion.ai.Harvest;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Forge 1.20.1 has no BlockDropsEvent (NeoForge does): what a villager breaks goes into its inventory (Harvest). Forge adds a dropXp flag; the 6-argument form calls this one.
 * Only a working villager's breaks are taken over (the rest of vanilla's dropResources is done here), so other
 * mods that change the getDrops call for players (Hexalia's Green Omen, for one) are left alone; a @Redirect on
 * that call clashed with theirs and crashed the game at start.
 */
@Mixin(Block.class)
public abstract class BlockDropsMixin {
    @Inject(method = "dropResources(Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/entity/BlockEntity;Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/item/ItemStack;Z)V", at = @At("HEAD"), cancellable = true, remap = false) // Forge's own method: no mapping, same name at runtime
    private static void mcaai$keepHarvest(BlockState state, Level level, BlockPos pos, BlockEntity be, Entity breaker, ItemStack tool, boolean dropXp, CallbackInfo ci) {
        if (!(level instanceof ServerLevel server)) {
            return;
        }
        var v = Harvest.blockKeeper(breaker);
        if (v == null) {
            return;
        }
        for (ItemStack s : Block.getDrops(state, server, pos, be, breaker, tool)) {
            ItemStack rest = Harvest.keep(v, s);
            if (!rest.isEmpty()) {
                Block.popResource(level, pos, rest); // inventory full: the rest drops as before
            }
        }
        state.spawnAfterBreak(server, pos, tool, dropXp);
        ci.cancel();
    }
}
