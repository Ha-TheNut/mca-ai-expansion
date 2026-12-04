package com.mcaaiexpansion.mixin;

//#if MC>=12100
import net.conczin.mca.network.HandleablePayload;
import net.conczin.mca.network.Network;
//#else
//$$ import net.conczin.mca.cobalt.network.Message;
//$$ import net.conczin.mca.cobalt.network.NetworkHandler;
//#endif
import com.mcaaiexpansion.McaNet;
import net.conczin.mca.network.s2c.VillagerMessage;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// Every villager line MCA puts in a player's chat leaves through here. MCA's own keyed lines are turned into words on
// the server (in the player's language) so chat and the talk menu show the same line, then copied into the villager's
// conversation for the talk menu and the AI.
//#if MC>=12100
@Mixin(value = Network.class, remap = false)
//#else
//$$ @Mixin(value = NetworkHandler.class, remap = false)
//#endif
public abstract class VillagerLinesMixin {
    @Unique
    private static final ThreadLocal<Boolean> MCAAI_RESENDING = new ThreadLocal<>();

    @Inject(method = "sendToPlayer", at = @At("HEAD"), cancellable = true, remap = false)
    //#if MC>=12100
    private static void mcaai$mirror(HandleablePayload payload, ServerPlayer player, CallbackInfo ci) {
    //#else
    //$$ private static void mcaai$mirror(Message payload, ServerPlayer player, CallbackInfo ci) {
    //#endif
        if (com.mcaaiexpansion.ai.DialogueBridge.capture(payload, player)) {
            ci.cancel(); // a village option chosen through chat: MCA's dialogue screen update goes to the AI instead
            return;
        }
        if (!(payload instanceof VillagerMessage m) || player == null) {
            return;
        }
        if (com.mcaaiexpansion.ai.Brain.ready() && com.mcaaiexpansion.ai.Concerns.chatter(McaNet.message(m))) {
            // other addons' scripted chatter on a timer (Townstead's "no rod in my pack"): not said in chat; the villager
            // keeps it in mind and says it in its own words when talked to
            String words = com.mcaaiexpansion.ai.McaLines.resolve(McaNet.message(m), player, McaNet.villager(m));
            com.mcaaiexpansion.ai.Concerns.note(McaNet.villager(m), words == null ? McaNet.message(m).getString() : words);
            ci.cancel();
            return;
        }
        if (com.mcaaiexpansion.ai.Brain.ready() && !com.mcaaiexpansion.ai.Speech.ours() && !Boolean.TRUE.equals(MCAAI_RESENDING.get())
                && !(McaNet.message(m).getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents)
                && !com.mcaaiexpansion.ai.Concerns.isOwnReply(McaNet.villager(m), McaNet.message(m).getString())
                && player.serverLevel().getEntity(McaNet.villager(m)) instanceof net.conczin.mca.entity.VillagerEntityMCA speaker) {
            // another addon's plain-text line (Townstead's story villagers calling the player over): in the villager's own words
            com.mcaaiexpansion.ai.Concerns.restate(speaker, player, McaNet.message(m).getString());
            ci.cancel();
            return;
        }
        if (com.mcaaiexpansion.ai.Gifts.reacting(McaNet.villager(m)) && McaNet.message(m).getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents t
                && t.getKey().contains("gift.")) {
            ci.cancel(); // MCA's scripted thanks for a gift: the villager says it in its own words instead (Gifts.react)
            return;
        }
        try {
            if (!Boolean.TRUE.equals(MCAAI_RESENDING.get()) && com.mcaaiexpansion.ai.McaLines.tooSoon(McaNet.message(m), player, McaNet.villager(m))) {
                ci.cancel(); // the same kind of line from this villager a moment ago: left out
                return;
            }
            if (!Boolean.TRUE.equals(MCAAI_RESENDING.get())
                    && com.mcaaiexpansion.Config.get(com.mcaaiexpansion.Config.CHAT_MIRROR::get, true)) {
                String words = com.mcaaiexpansion.ai.McaLines.resolve(McaNet.message(m), player, McaNet.villager(m));
                if (words != null) {
                    ci.cancel();
                    MCAAI_RESENDING.set(true);
                    try {
                        McaNet.send(McaNet.line(McaNet.prefix(m), Component.literal(words).withStyle(McaNet.message(m).getStyle()), McaNet.villager(m)), player);
                    } finally {
                        MCAAI_RESENDING.remove();
                    }
                    return; // the resent line is mirrored on its way out
                }
            }
            com.mcaaiexpansion.ai.Mirror.sent(player, McaNet.villager(m), McaNet.message(m));
        } catch (Throwable ignored) {
            // never stop the line itself
        }
    }
}
