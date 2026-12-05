package com.mcaaiexpansion.mixin;

import com.mcaaiexpansion.ai.Concerns;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Townstead: a persona with a story for the player calls them over in chat ("Sorry, could I borrow you for a moment?").
 * The line stays Townstead's own; it also goes into the villager's conversation memory, so the villager knows it asked
 * and why when the player answers in chat.
 */
@Pseudo
@Mixin(targets = "com.aetherianartificer.townstead.story.StoryCalls", remap = false)
public abstract class TownsteadStoryCallMixin {
    @Inject(method = "callOut", at = @At("TAIL"), remap = false, require = 0)
    private static void mcaai$called(ServerPlayer p, VillagerEntityMCA v, @Coerce Object ink, CallbackInfo ci) {
        try {
            Object line = ink.getClass().getMethod("line").invoke(ink);
            String text = line == null ? "" : line.toString();
            try {
                text = (String) Class.forName("com.aetherianartificer.townstead.story.StoryText")
                        .getMethod("resolve", String.class, java.util.function.UnaryOperator.class)
                        .invoke(null, text, java.util.function.UnaryOperator.<String>identity());
            } catch (Throwable ignored) {
                // the raw line will do
            }
            Concerns.calledOver(v, p, text);
        } catch (Throwable t) {
            com.mcaaiexpansion.McaAiExpansion.warnOnce("townstead:storycall", "Could not note a Townstead story call", t);
        }
    }
}
