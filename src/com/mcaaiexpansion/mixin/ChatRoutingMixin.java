package com.mcaaiexpansion.mixin;

import com.mcaaiexpansion.Config;
import com.mcaaiexpansion.ai.ChatRouting;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.ai.chatAI.ChatAI;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Optional;

// MCA picks the villager a chat message is for by any nearby villager's name appearing in it, so asking Gerd about
// Chresten goes to Chresten. Use ChatRouting instead (addressed name, gaze, current conversation, then any name).
@Mixin(value = ChatAI.class, remap = false)
public abstract class ChatRoutingMixin {
    @Inject(method = "getVillagerForConversation", at = @At("HEAD"), cancellable = true, remap = false)
    private static void mcaai$route(ServerPlayer player, String message, CallbackInfoReturnable<Optional<VillagerEntityMCA>> cir) {
        if (!Config.get(Config.CHAT_SMART_ROUTING::get, true)) {
            return;
        }
        try {
            cir.setReturnValue(ChatRouting.route(player, message));
        } catch (Throwable ignored) {
            // fall back to MCA
        }
    }
}
