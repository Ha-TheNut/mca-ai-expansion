package com.mcaaiexpansion.mixin;

import com.mcaaiexpansion.ai.Contracts;
import com.mcaaiexpansion.ai.Trees;
import com.mcaaiexpansion.ai.WorkArea;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.ai.brain.tasks.chore.ChoppingTask;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;

/**
 * MCA's woodcutters only see a tree whose bottom log stands on plain grass or dirt and that reaches leaves within 8 logs
 * straight up, and fell only that straight column. So trees on podzol, moss or mud, tall trees, trees with bent trunks
 * or branches (acacia, big oak, most modded trees) are never chopped, or are left with their branches hanging in the
 * air. Here a tree is whatever Trees says (connected logs with natural leaves at the crown), and the whole tree is felled.
 */
@Mixin(value = ChoppingTask.class, remap = false)
public abstract class TreeStartMixin {
    @Inject(method = "isTreeStartLog", at = @At("HEAD"), cancellable = true, remap = false)
    private void mcaai$anyTree(ServerLevel world, BlockPos origin, CallbackInfoReturnable<Boolean> cir) {
        try {
            if (Trees.isTreeStart(world, origin)) {
                cir.setReturnValue(true);
            }
            // otherwise MCA decides (it says no to everything we say no to)
        } catch (Throwable ignored) {
            // MCA's own check
        }
    }

    /** The whole tree, branches and all; each log costs the axe one use and goes where MCA would put it (or the hirer's). */
    @Inject(method = "destroyTree", at = @At("HEAD"), cancellable = true, remap = false)
    private void mcaai$wholeTree(ServerLevel level, BlockPos base, CallbackInfo ci) {
        VillagerEntityMCA v = WorkArea.current();
        if (v == null) {
            return; // not inside a chore tick we know: MCA's own way
        }
        try {
            List<BlockPos> logs = Trees.logs(level, base);
            if (logs.size() <= 1) {
                return; // nothing more than MCA would do
            }
            ItemStack tool = v.getItemInHand(v.getDominantHand());
            for (BlockPos p : logs) {
                if (tool.isEmpty()) {
                    break; // the axe broke: the rest stays standing, like MCA
                }
                BlockState state = level.getBlockState(p);
                if (!state.is(BlockTags.LOGS) || !level.destroyBlock(p, false, v)) {
                    continue;
                }
                Contracts.addYield(v, v.getInventory(), new ItemStack(state.getBlock(), 1));
                tool.hurtAndBreak(1, v, EquipmentSlot.MAINHAND);
            }
            ci.cancel();
        } catch (Throwable ignored) {
            // MCA's own way
        }
    }
}
