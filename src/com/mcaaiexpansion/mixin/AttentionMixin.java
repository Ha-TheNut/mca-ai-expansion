package com.mcaaiexpansion.mixin;

import com.mcaaiexpansion.ai.Attention;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.minecraft.world.entity.npc.Villager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// A villager in conversation walks up to the player after replying (like MCA's own message delivery), then stands
// still facing them. Runs right after the brain picked a walk and before the villager moves, so strolling, chores and
// patrols can't nudge it while it is talking.
@Mixin(value = Villager.class, remap = false)
public abstract class AttentionMixin {
    @Inject(method = "customServerAiStep", at = @At("TAIL"), remap = false)
    private void mcaai$payAttention(CallbackInfo ci) {
        if ((Object) this instanceof VillagerEntityMCA v && !v.level().isClientSide()) {
            try {
                Attention.tick(v);
            } catch (Throwable t) {
                com.mcaaiexpansion.McaAiExpansion.warnOnce("attention", "conversation attention failed", t);
            }
        }
    }
}
