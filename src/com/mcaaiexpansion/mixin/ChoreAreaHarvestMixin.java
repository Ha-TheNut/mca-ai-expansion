package com.mcaaiexpansion.mixin;

import com.mcaaiexpansion.ai.WorkArea;
import net.conczin.mca.entity.ai.brain.tasks.chore.HarvestingTask;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.util.List;
import java.util.function.Predicate;

/** Farming: under a work contract (or an unpaid chore) MCA's block search looks in the work area only (WorkArea.search). */
@Mixin(value = HarvestingTask.class, remap = false)
public abstract class ChoreAreaHarvestMixin {
    @Redirect(method = {"searchCrop", "searchUnusedFarmLand"}, require = 1, remap = false, at = @At(value = "INVOKE",
            target = "Lnet/conczin/mca/entity/ai/TaskUtils;getNearbyBlocks(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/Level;Ljava/util/function/Predicate;II)Ljava/util/List;"))
    private List<BlockPos> mcaai$inArea(BlockPos origin, Level level, Predicate<BlockState> what, int rx, int ry) {
        return WorkArea.searchOrNearby(origin, level, what, rx, ry);
    }
}
