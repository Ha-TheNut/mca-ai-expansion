package com.mcaaiexpansion.mixin;

import com.mcaaiexpansion.ai.WorkArea;
import net.conczin.mca.entity.ai.brain.tasks.chore.ChoppingTask;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.util.List;
import java.util.function.Predicate;

/** Woodcutting: under a work contract (or an unpaid chore) MCA's block search looks in the work area only (WorkArea.search). */
@Mixin(value = ChoppingTask.class, remap = false)
public abstract class ChoreAreaChopMixin {
    @Redirect(method = {"tick"}, require = 1, remap = false, at = @At(value = "INVOKE",
            target = "Lnet/conczin/mca/entity/ai/TaskUtils;getNearbyBlocks(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/Level;Ljava/util/function/Predicate;II)Ljava/util/List;"))
    private List<BlockPos> mcaai$inArea(BlockPos origin, Level level, Predicate<BlockState> what, int rx, int ry) {
        return WorkArea.searchOrNearby(origin, level, what, rx, ry);
    }

    /** MCA 7.8 only (7.7 has no such method): stand beside the trunk, not on the treetop (Trees.beside). */
    @ModifyArg(method = "tick", require = 0, remap = false, index = 0, at = @At(value = "INVOKE", remap = false,
            target = "Lnet/conczin/mca/entity/ai/brain/tasks/chore/ChoppingTask;moveTowardsChorePosition"))
    private BlockPos mcaai$besideTrunk(BlockPos tree) {
        try {
            net.conczin.mca.entity.VillagerEntityMCA v = WorkArea.current();
            return v == null ? tree : com.mcaaiexpansion.ai.Trees.beside(v, tree);
        } catch (Throwable t) {
            return tree;
        }
    }
}
