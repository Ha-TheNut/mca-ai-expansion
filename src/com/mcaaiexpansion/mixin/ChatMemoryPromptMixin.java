package com.mcaaiexpansion.mixin;

import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.ai.chatAI.modules.PersonalityModule;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Tuple;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

// With memory kept across restarts, the AI still answered "have we spoken before?" with "not really": MCA's prompt
// says "<villager> barely knows <player>" (that is the hearts level) and the old messages carry no time, so the model
// treats the conversation as new. Tell it the earlier messages are real memories and how long ago the last talk was.
@Mixin(value = PersonalityModule.class, remap = false)
public abstract class ChatMemoryPromptMixin {
    @Inject(method = "apply", at = @At("TAIL"), remap = false)
    private static void mcaai$memoryContext(List<String> input, VillagerEntityMCA villager, ServerPlayer player, CallbackInfo ci) {
        try {
            List<Tuple<String, String>> mem = com.mcaaiexpansion.ChatMemory.memory().get(villager.getUUID());
            int said = 0;
            if (mem != null) {
                for (Tuple<String, String> t : mem) {
                    if ("user".equals(t.getA())) {
                        said++;
                    }
                }
            }
            if (said == 0) {
                input.add("You do not remember talking with anyone recently.");
                return;
            }
            Long last = com.mcaaiexpansion.ChatMemory.lastInteractions().get(villager.getUUID());
            String when = "";
            if (last != null) {
                long ticks = Math.max(0, villager.level().getGameTime() - last);
                when = ticks < 1200 ? ", the last just now"
                        : ticks < 24000 ? ", the last about " + (ticks / 1200) + " minutes ago"
                        : ", the last about " + (ticks / 24000) + " days ago";
            }
            input.add("The earlier messages in this conversation are your real memories of past talks (" + said
                    + " things people said to you" + when + "); remember them and refer back to them when asked. "
                    + "How well you know someone describes your friendship, not whether you have talked before.");
        } catch (Throwable ignored) {
            // never break the chat over this
        }
    }
}
