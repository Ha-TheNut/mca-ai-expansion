package com.mcaaiexpansion.mixin;

import com.mcaaiexpansion.Config;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.ai.ConversationManager;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// MCA queues every chat AI reply as a "deliver message" brain task: the villager has to walk to within 3 blocks of
// the player before it speaks, which on a busy server (or with a villager staying put, working or sleeping) adds many
// seconds to every answer. Only the chat AI uses this overload (greetings use the Message one), so deliver AI replies
// at once instead: the villager looks at the player and speaks (heard within 20 blocks, as before).
@Mixin(value = ConversationManager.class, remap = false)
public abstract class InstantReplyMixin {
    @Shadow(remap = false)
    @Final
    private VillagerEntityMCA entity;

    @Inject(method = "addMessage(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/network/chat/MutableComponent;)V",
            at = @At("HEAD"), cancellable = true, remap = false)
    private void mcaai$replyNow(Entity receiver, MutableComponent text, CallbackInfo ci) {
        if (!Config.get(Config.CHAT_INSTANT_REPLIES::get, true) || this.entity.getServer() == null) {
            return;
        }
        ci.cancel();
        VillagerEntityMCA villager = this.entity;
        villager.getServer().execute(() -> {
            if (!villager.isAlive()) {
                return;
            }
            if (receiver != null) {
                villager.getLookControl().setLookAt(receiver, 30.0F, 30.0F);
            }
            com.mcaaiexpansion.ai.Speech.say(villager, text);
        });
    }
}
