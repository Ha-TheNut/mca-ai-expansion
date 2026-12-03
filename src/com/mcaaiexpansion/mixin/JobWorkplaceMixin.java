package com.mcaaiexpansion.mixin;

import com.mcaaiexpansion.ai.Jobs;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.ai.Residency;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// MCA's own "set workplace" button is a clear order to work: it ends "stay without a job".
@Mixin(value = Residency.class, remap = false)
public abstract class JobWorkplaceMixin {
    @Shadow(remap = false)
    @Final
    private VillagerEntityMCA entity;

    @Inject(method = "setWorkplace(Lnet/minecraft/server/level/ServerPlayer;)V", at = @At("HEAD"), remap = false)
    private void mcaai$mayWork(ServerPlayer player, CallbackInfo ci) {
        Jobs.release(this.entity);
    }
}
