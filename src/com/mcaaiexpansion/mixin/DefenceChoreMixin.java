package com.mcaaiexpansion.mixin;

import com.mcaaiexpansion.ai.Defence;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.ai.brain.tasks.chore.HuntingTask;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** A guard called out to defend the village leaves hunting be until it is safe (the other chores: ChoreAreaMixin). */
@Mixin(value = HuntingTask.class, remap = false)
public abstract class DefenceChoreMixin {
    @Inject(method = "tick(Lnet/minecraft/server/level/ServerLevel;Lnet/conczin/mca/entity/VillagerEntityMCA;J)V", at = @At("HEAD"),
            cancellable = true, remap = false)
    private void mcaai$defenceFirst(ServerLevel world, VillagerEntityMCA villager, long time, CallbackInfo ci) {
        if (Defence.choreWaits(villager)) {
            ci.cancel();
        }
    }
}
