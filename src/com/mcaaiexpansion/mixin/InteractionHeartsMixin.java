package com.mcaaiexpansion.mixin;

import com.mcaaiexpansion.Config;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.ai.brain.VillagerBrain;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Mob;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

// MCA's own interactions (Interact: chat, joke, hug, flirt, kiss...) reward hearts through rewardHearts, at 3 to 12 a
// time, and so do other MCA addons. Only with slowMcaHearts on are gains there scaled down, capped and counted in the
// daily warmth limit; by default they are left alone. Losses are always left alone.
@Mixin(value = VillagerBrain.class, remap = false)
public abstract class InteractionHeartsMixin {
    @Shadow(remap = false)
    @Final
    private Mob entity;

    @ModifyVariable(method = "rewardHearts", at = @At("HEAD"), argsOnly = true, ordinal = 0, remap = false)
    private int mcaai$dailyWarmth(int hearts, ServerPlayer player) {
        if (hearts <= 0 || player == null || !(this.entity instanceof VillagerEntityMCA v)
                || !Config.get(Config.CHAT_HEARTS_SLOW_MCA::get, false)) {
            return hearts; // by default MCA's (and other addons') hearts are left as they are
        }
        try {
            int max = Config.get(Config.CHAT_HEARTS_INTERACTION_MAX::get, 4);
            int scaled = Math.max(1, Math.min(max, (hearts + 1) / 2));
            int allowed = com.mcaaiexpansion.ai.Feelings.budget(v, player, scaled);
            if (allowed != hearts) {
                com.mcaaiexpansion.McaAiExpansion.LOG.info("[hearts] {} <- {} interaction: +{} (MCA's +{})", v.getName().getString(), player.getScoreboardName(), allowed, hearts);
            }
            return allowed;
        } catch (Throwable t) {
            return hearts;
        }
    }
}
