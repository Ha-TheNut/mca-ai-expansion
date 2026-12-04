package com.mcaaiexpansion.mixin;

import com.mcaaiexpansion.Config;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.registry.SoundsMCA;
import net.minecraft.sounds.SoundEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

// MCA's happy mood plays a laugh as the villager's idle sound, so a cheerful crowd laughs at nothing all day. Only a share
// of those idle laughs is kept (idleLaughShare); a villager who laughs at something in conversation still laughs aloud.
@Mixin(value = VillagerEntityMCA.class, remap = false)
public abstract class IdleLaughMixin {
    @Inject(method = "getAmbientSound", at = @At("RETURN"), cancellable = true, remap = true) // a Minecraft method
    private void mcaai$fewerIdleLaughs(CallbackInfoReturnable<SoundEvent> cir) {
        SoundEvent s = cir.getReturnValue();
        if (s != SoundsMCA.VILLAGER_MALE_LAUGH && s != SoundsMCA.VILLAGER_FEMALE_LAUGH) {
            return;
        }
        double keep = Config.get(Config.LIFE_IDLE_LAUGH::get, 0.25);
        VillagerEntityMCA v = (VillagerEntityMCA) (Object) this;
        if (v.getRandom().nextDouble() >= keep) {
            cir.setReturnValue(SoundsMCA.SILENT);
        }
    }
}
