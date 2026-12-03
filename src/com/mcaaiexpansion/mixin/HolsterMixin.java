package com.mcaaiexpansion.mixin;

import com.mcaaiexpansion.ai.Combat;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.ai.brain.tasks.EquipmentTask;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

// "Put your sword away": MCA's equipment task (guards on duty) pulls the weapon straight back out. While a villager has
// holstered on request, MCA's equipment task waits (until it fights or draws again, or a few minutes pass).
@Mixin(value = EquipmentTask.class, remap = false)
public abstract class HolsterMixin {
    @Inject(method = "checkExtraStartConditions(Lnet/minecraft/server/level/ServerLevel;Lnet/conczin/mca/entity/VillagerEntityMCA;)Z",
            at = @At("HEAD"), cancellable = true, remap = false)
    private void mcaai$holstered(ServerLevel level, VillagerEntityMCA v, CallbackInfoReturnable<Boolean> cir) {
        if (Combat.holstered(v)) {
            cir.setReturnValue(false);
        }
    }
}
