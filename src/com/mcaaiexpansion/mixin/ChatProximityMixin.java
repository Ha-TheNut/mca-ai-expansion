package com.mcaaiexpansion.mixin;

import com.mcaaiexpansion.Config;
import com.mcaaiexpansion.McaAiExpansion;
import net.conczin.mca.entity.ai.chatAI.ChatAI;
import net.minecraft.network.chat.ChatType;
import net.minecraft.network.chat.PlayerChatMessage;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// Players talk to villagers in normal chat, so with several players online everyone sees every conversation. MCA
// already sends the villager's reply only to players within 20 blocks; this does the same for the player's side:
// a chat message MCA treats as villager talk goes only to players within chat.range. Other chat is untouched.
@Mixin(value = ServerGamePacketListenerImpl.class, remap = false)
public abstract class ChatProximityMixin {
    @Shadow(remap = false)
    public ServerPlayer player;

    @Inject(method = "broadcastChatMessage(Lnet/minecraft/network/chat/PlayerChatMessage;)V", at = @At("HEAD"),
            cancellable = true, remap = false)
    private void mcaai$villagerChatNearbyOnly(PlayerChatMessage message, CallbackInfo ci) {
        if (!Config.get(Config.CHAT_NEARBY_ONLY::get, true)) {
            return;
        }
        String text = message.signedContent();
        if (text == null || text.startsWith("/")) {
            return;
        }
        try {
            if (ChatAI.getVillagerForConversation(this.player, text).isEmpty()) {
                return;
            }
        } catch (Throwable t) {
            return; // MCA changed or chat AI not set up
        }
        ci.cancel();
        double range = Config.get(Config.CHAT_RANGE::get, 20.0);
        ChatType.Bound bound = ChatType.bind(ChatType.CHAT, this.player);
        for (ServerPlayer p : this.player.serverLevel().players()) {
            if (p == this.player || p.distanceTo(this.player) <= range) {
                p.connection.sendPlayerChatMessage(message, bound);
            }
        }
        McaAiExpansion.LOG.info("[villager chat, nearby only] <{}> {}", this.player.getScoreboardName(), text);
    }
}
