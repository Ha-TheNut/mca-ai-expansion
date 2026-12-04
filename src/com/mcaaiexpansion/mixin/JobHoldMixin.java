package com.mcaaiexpansion.mixin;

import com.mcaaiexpansion.ai.Jobs;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.minecraft.world.entity.npc.VillagerData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// Someone told to have no job does not take the next free workstation they walk past.
@Mixin(value = VillagerEntityMCA.class, remap = false, priority = 900) // before other addons' setVillagerData hooks (Townstead clothing)
public abstract class JobHoldMixin {
    @Inject(method = "setVillagerData(Lnet/minecraft/world/entity/npc/VillagerData;)V", at = @At("HEAD"), cancellable = true, remap = true) // a Minecraft method
    private void mcaai$stayJobless(VillagerData data, CallbackInfo ci) {
        try {
            if (Jobs.blocks((VillagerEntityMCA) (Object) this, data.getProfession())) {
                ci.cancel();
            }
        } catch (Throwable ignored) {
            // never get in the way of MCA
        }
    }
}
