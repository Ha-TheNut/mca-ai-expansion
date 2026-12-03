package com.mcaaiexpansion.mixin;

import com.mcaaiexpansion.Config;
import com.mcaaiexpansion.McaAiExpansion;
import com.mcaaiexpansion.ai.Brain;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.ai.chatAI.OpenAIChatAI;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Optional;

// Hand MCA's chat AI answer to the smart brain (tools, situation, hearts/rank policy) when brain.enabled.
@Mixin(value = OpenAIChatAI.class, remap = false, priority = 900)
public abstract class BrainMixin {
    @Unique
    private static boolean mcaai$logged;

    @Inject(method = "answer", at = @At("HEAD"), cancellable = true, remap = false)
    private void mcaai$smartBrain(ServerPlayer player, VillagerEntityMCA villager, String msg,
                                  CallbackInfoReturnable<Optional<String>> cir) {
        if (!Config.get(Config.BRAIN_ENABLED::get, true) || !Brain.ready()) { // off, or no key yet: MCA answers as it always does
            if (com.mcaaiexpansion.ai.ChatRouting.isFarewell(msg)) {
                com.mcaaiexpansion.ai.ChatRouting.endTalk(player, villager);
            } else {
                com.mcaaiexpansion.ai.ChatRouting.talking(player, villager);
            }
            return;
        }
        if (!mcaai$logged) {
            mcaai$logged = true;
            McaAiExpansion.LOG.info("Smart villager brain active");
        }
        java.util.List<java.util.UUID> group = com.mcaaiexpansion.ai.GroupBrain.take(player, msg);
        if (group != null) {
            com.mcaaiexpansion.ai.GroupBrain.answer(player, group, msg);
            cir.setReturnValue(java.util.Optional.empty());
            return;
        }
        cir.setReturnValue(Brain.answer(player, villager, msg));
    }
}
