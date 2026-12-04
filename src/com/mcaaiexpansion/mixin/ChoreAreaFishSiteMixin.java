package com.mcaaiexpansion.mixin;

import com.mcaaiexpansion.ai.WorkArea;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.minecraft.core.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * MCA 7.8: fishing finds water with its own search (FishingSiteSearch), which starts from where the villager stands.
 * Under a work contract (or an unpaid chore) it starts from the work area instead, so the villager fishes there.
 * Not in MCA 7.7 (which uses TaskUtils.getNearbyBlocks: ChoreAreaFishMixin).
 */
@Mixin(targets = "net.conczin.mca.entity.ai.brain.tasks.chore.FishingSiteSearch", remap = false)
public abstract class ChoreAreaFishSiteMixin {
    @Redirect(method = "tick", require = 0, remap = false,
            at = @At(value = "INVOKE", target = "Lnet/conczin/mca/entity/VillagerEntityMCA;blockPosition()Lnet/minecraft/core/BlockPos;"))
    private BlockPos mcaai$fromWorkArea(VillagerEntityMCA villager) {
        try {
            BlockPos c = WorkArea.centre(villager);
            if (c != null) {
                return c;
            }
        } catch (Throwable ignored) {
            // where the villager stands
        }
        return villager.blockPosition();
    }
}
