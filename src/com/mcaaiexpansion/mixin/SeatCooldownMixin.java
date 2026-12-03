package com.mcaaiexpansion.mixin;

import com.mcaaiexpansion.ai.Seats;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

// A villager that just stood up from a seat would be grabbed by the same seat again at once (Create seats seat any mob
// on them). For a while after standing up, villagers do not sit down on seats.
@Mixin(value = Entity.class, remap = false)
public abstract class SeatCooldownMixin {
    @Inject(method = "startRiding(Lnet/minecraft/world/entity/Entity;Z)Z", at = @At("HEAD"), cancellable = true, remap = false)
    private void mcaai$noReseat(Entity vehicle, boolean force, CallbackInfoReturnable<Boolean> cir) {
        if ((Object) this instanceof VillagerEntityMCA v && !v.level().isClientSide() && Seats.isSeat(vehicle) && Seats.coolingDown(v)) {
            cir.setReturnValue(false);
        }
    }
}
