package com.mcaaiexpansion.mixin;

import net.conczin.mca.entity.VillagerEntityMCA;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

// Scaffolding is climbable: any villager walking into one of our builders' columns was carried up it, then stood stranded
// on the frame of the build. Villagers never climb our columns (builders are put on top); they walk through the column.
@Mixin(LivingEntity.class)
public abstract class ScaffoldClimbMixin {
    @Inject(method = "onClimbable", at = @At("HEAD"), cancellable = true)
    private void mcaai$noClimbingBuildScaffolding(CallbackInfoReturnable<Boolean> cir) {
        if ((Object) this instanceof VillagerEntityMCA v && com.mcaaiexpansion.build.Builds.ourScaffold(v)) {
            cir.setReturnValue(false);
        }
    }
}
