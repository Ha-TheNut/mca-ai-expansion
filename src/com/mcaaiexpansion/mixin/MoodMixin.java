package com.mcaaiexpansion.mixin;

import com.mcaaiexpansion.Config;
import com.mcaaiexpansion.McaAiExpansion;
import net.conczin.mca.entity.ai.brain.VillagerBrain;
import net.minecraft.world.entity.Mob;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// MCA rolls a new villager's mood uniformly from -15 to +15 and nothing moves it again except players, so half of
// every new village starts unhappy and the worst ones cry forever. New villagers start content (config mood.startMin
// .. startMax) and villagers below mood.recoveryTarget drift up one point every mood.recoveryMinutes. Players can
// still push mood higher or lower; recovery is slow so real anger lasts.
@Mixin(value = VillagerBrain.class, remap = false)
public abstract class MoodMixin {
    @Unique
    private static boolean mcaai$logged;

    @Shadow(remap = false)
    @Final
    private Mob entity;

    @Shadow(remap = false)
    public abstract int getMoodValue();

    @Shadow(remap = false)
    public abstract void modifyMoodValue(int value);

    @Inject(method = "randomize(Lnet/conczin/mca/entity/ai/relationship/AgeState;)V", at = @At("TAIL"), remap = false)
    private void mcaai$contentStart(CallbackInfo ci) {
        int lo = Config.get(Config.MOOD_START_MIN::get, 2);
        int hi = Math.max(lo, Config.get(Config.MOOD_START_MAX::get, 12));
        int target = lo + this.entity.getRandom().nextInt(hi - lo + 1);
        modifyMoodValue(target - getMoodValue());
    }

    // HEAD: a TAIL hook on think() never runs
    @Inject(method = "think()V", at = @At("HEAD"), remap = false)
    private void mcaai$moodRecovers(CallbackInfo ci) {
        int minutes = Config.get(Config.MOOD_RECOVERY_MINUTES::get, 5);
        if (minutes <= 0 || this.entity.level().isClientSide() || this.entity.tickCount % (minutes * 1200) != 0) {
            return;
        }
        if (getMoodValue() < Config.get(Config.MOOD_RECOVERY_TARGET::get, 5)) {
            modifyMoodValue(1);
            if (!mcaai$logged) {
                mcaai$logged = true;
                McaAiExpansion.LOG.info("Mood recovery active (first villager raised to {})", getMoodValue());
            }
        }
    }
}
