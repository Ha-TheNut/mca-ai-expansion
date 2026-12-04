package com.mcaaiexpansion.mixin;

import com.mcaaiexpansion.ai.Activities;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

// "Bettina (Having breakfast)", the same way MCA shows "(Following)" or "(Chopping)".
@Mixin(value = VillagerEntityMCA.class, remap = false)
public abstract class ActivityNameMixin {
    @Inject(method = "getDisplayName()Lnet/minecraft/network/chat/Component;", at = @At("RETURN"), cancellable = true, remap = true) // a Minecraft method: its name is remapped on Forge
    private void mcaai$activity(CallbackInfoReturnable<Component> cir) {
        String doing = Activities.get(((VillagerEntityMCA) (Object) this).getUUID());
        if (doing != null && cir.getReturnValue() != null) {
            Component base = doing.equals("On a date") ? ((VillagerEntityMCA) (Object) this).getName() : cir.getReturnValue(); // instead of "(Following)"
            cir.setReturnValue(base.copy().append(" (" + doing + ")"));
        }
    }
}
