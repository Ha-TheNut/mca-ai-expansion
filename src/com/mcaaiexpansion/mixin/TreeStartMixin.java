package com.mcaaiexpansion.mixin;

import net.conczin.mca.entity.ai.brain.tasks.chore.ChoppingTask;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * MCA's woodcutters only see a tree whose bottom log stands on plain grass or dirt and that reaches leaves within 8 logs
 * straight up, so trees on podzol, moss, coarse dirt or mud, tall trees, and most modded trees (branches, leaves beside
 * the top rather than above it) are never chopped: the villager wanders about drawing and putting away its axe. A tree
 * start here is a log standing on any dirt-like ground (MCA's own list, the dirt tag, moss, grass, sand for palms) with
 * up to 40 logs above it, and leaves above or around its top.
 */
@Mixin(value = ChoppingTask.class, remap = false)
public abstract class TreeStartMixin {
    private static final int MAX_LOGS = 40;

    @Inject(method = "isTreeStartLog", at = @At("HEAD"), cancellable = true, remap = false)
    private void mcaai$anyTree(ServerLevel world, BlockPos origin, CallbackInfoReturnable<Boolean> cir) {
        try {
            if (!world.getBlockState(origin).is(BlockTags.LOGS)) {
                return; // MCA says no as well
            }
            BlockState below = world.getBlockState(origin.below());
            if (below.is(BlockTags.LOGS) || !mcaai$ground(below)) {
                return; // not the bottom of a tree: let MCA decide (it says no)
            }
            BlockPos.MutableBlockPos p = origin.mutable();
            for (int i = 0; i < MAX_LOGS; i++) {
                p.move(0, 1, 0);
                if (world.getBlockState(p).is(BlockTags.LOGS)) {
                    continue;
                }
                // p is just above the top log: leaves on it or next to the top, as most trees (and modded ones) have
                BlockPos top = p.below();
                for (BlockPos n : BlockPos.betweenClosed(top.offset(-1, 0, -1), top.offset(1, 1, 1))) {
                    if (world.getBlockState(n).is(BlockTags.LEAVES)) {
                        cir.setReturnValue(true);
                        return;
                    }
                }
                return; // a bare log column (a house wall, a fence post): MCA decides, and it says no
            }
        } catch (Throwable ignored) {
            // MCA's own check
        }
    }

    private static boolean mcaai$ground(BlockState s) {
        return s.is(BlockTags.DIRT) || s.is(BlockTags.SAND) || s.is(net.minecraft.world.level.block.Blocks.GRASS_BLOCK)
                || s.is(net.minecraft.world.level.block.Blocks.MOSS_BLOCK) || s.is(net.minecraft.world.level.block.Blocks.SNOW_BLOCK)
                || s.is(BlockTags.NYLIUM);
    }
}
