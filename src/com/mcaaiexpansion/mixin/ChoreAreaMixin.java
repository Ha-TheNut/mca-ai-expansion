package com.mcaaiexpansion.mixin;

import com.mcaaiexpansion.ai.WorkArea;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.ai.brain.tasks.chore.ChoppingTask;
import net.conczin.mca.entity.ai.brain.tasks.chore.FishingTask;
import net.conczin.mca.entity.ai.brain.tasks.chore.HarvestingTask;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Marks which villager's chore is running, so its block searches can be kept inside a paid work area (WorkArea) and
 * what it turns up can be told apart (greedy villagers find less on unpaid chores); relaxed villagers work slower.
 */
@Mixin(value = {ChoppingTask.class, HarvestingTask.class, FishingTask.class}, remap = false)
public abstract class ChoreAreaMixin {
    @Inject(method = "start", at = @At("HEAD"), remap = false)
    private void mcaai$enter(ServerLevel world, VillagerEntityMCA villager, long time, CallbackInfo ci) {
        WorkArea.enter(villager);
    }

    /** Relaxed villagers work at three quarters speed: every fourth chore tick is skipped. */
    @Inject(method = "tick", at = @At("HEAD"), cancellable = true, remap = false)
    private void mcaai$enterTick(ServerLevel world, VillagerEntityMCA villager, long time, CallbackInfo ci) {
        if (com.mcaaiexpansion.ai.Defence.choreWaits(villager) || com.mcaaiexpansion.ai.Personalities.skipChoreTick(villager)) { // before enter(): leave() may not run
            // called out to defend the village: the chore waits
            ci.cancel();
            return;
        }
        WorkArea.enter(villager);
    }

    @Inject(method = {"tick", "start"}, at = @At("RETURN"), remap = false)
    private void mcaai$leave(ServerLevel world, VillagerEntityMCA villager, long time, CallbackInfo ci) {
        WorkArea.leave();
    }
}
