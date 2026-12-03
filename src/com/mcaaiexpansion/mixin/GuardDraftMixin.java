package com.mcaaiexpansion.mixin;

import com.mcaaiexpansion.McaAiExpansion;
import com.mcaaiexpansion.ai.Jobs;
import net.conczin.mca.server.world.data.Village;
import net.conczin.mca.server.world.data.villageComponents.VillageGuardsManager;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// MCA's guard draft, respecting guards dismissed by talking and villagers told to stay jobless. If it fails, MCA's own runs.
@Mixin(value = VillageGuardsManager.class, remap = false)
public abstract class GuardDraftMixin {
    @Shadow(remap = false)
    @Final
    private Village village;

    @Inject(method = "spawnGuards(Lnet/minecraft/server/level/ServerLevel;)V", at = @At("HEAD"), cancellable = true, remap = false)
    private void mcaai$draft(ServerLevel level, CallbackInfo ci) {
        try {
            Jobs.draft(this.village, level);
            ci.cancel();
        } catch (Throwable t) {
            McaAiExpansion.warnOnce("guard-draft:" + t.getClass().getName(), "Guard draft failed; using MCA's own", t);
        }
    }
}
