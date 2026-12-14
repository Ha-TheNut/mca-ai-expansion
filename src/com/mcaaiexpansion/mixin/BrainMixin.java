package com.mcaaiexpansion.mixin;

import com.mcaaiexpansion.Config;
import com.mcaaiexpansion.McaAiExpansion;
import com.mcaaiexpansion.ai.Brain;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.ai.chatAI.OpenAIChatAI;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Hand MCA's chat AI answer to the smart brain (tools, situation, hearts/rank policy) when brain.enabled.
 * MCA 7.7 asks OpenAIChatAI.answer on a background thread and waits; MCA 7.8 (and its 1.20.1 branch) call
 * requestAndApply, which returns the answer later. Only the one MCA has attaches (require = 0 on both).
 */
@Mixin(value = OpenAIChatAI.class, remap = false, priority = 900)
public abstract class BrainMixin {
    @Unique
    private static boolean mcaai$logged;

    @Unique
    private static final ExecutorService MCAAI_CHAT = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "MCA AI Expansion chat");
        t.setDaemon(true);
        return t;
    });

    /** MCA 7.7: the answer, on MCA's own background thread. */
    @Inject(method = "answer", at = @At("HEAD"), cancellable = true, remap = false, require = 0)
    private void mcaai$smartBrain(ServerPlayer player, VillagerEntityMCA villager, String msg,
                                  CallbackInfoReturnable<Optional<String>> cir) {
        if (mcaai$ours(player, villager, msg)) {
            cir.setReturnValue(mcaai$answer(player, villager, msg));
        }
    }

    /** MCA 7.8: the answer comes later; it is worked out on the mod's own threads, never the server thread. */
    @Inject(method = "requestAndApply", at = @At("HEAD"), cancellable = true, remap = false, require = 0)
    private void mcaai$smartBrainAsync(ServerPlayer player, VillagerEntityMCA villager, String msg, MinecraftServer server,
                                       CallbackInfoReturnable<CompletableFuture<Optional<String>>> cir) {
        if (mcaai$ours(player, villager, msg)) {
            cir.setReturnValue(CompletableFuture.supplyAsync(() -> mcaai$answer(player, villager, msg), MCAAI_CHAT));
        }
    }

    /** Does the smart brain answer this? If not, keep track of the conversation for MCA's own answer. */
    @Unique
    private static boolean mcaai$ours(ServerPlayer player, VillagerEntityMCA villager, String msg) {
        if (!Config.get(Config.BRAIN_ENABLED::get, true) || !Brain.ready() && !com.mcaaiexpansion.ai.Player2.waiting()) { // off, or no key yet: MCA answers as it always does
            if (com.mcaaiexpansion.ai.ChatRouting.isFarewell(msg)) {
                com.mcaaiexpansion.ai.ChatRouting.endTalk(player, villager);
            } else {
                com.mcaaiexpansion.ai.ChatRouting.talking(player, villager);
            }
            return false;
        }
        if (!mcaai$logged) {
            mcaai$logged = true;
            McaAiExpansion.LOG.info("Smart villager brain active");
        }
        return true;
    }

    @Unique
    private static Optional<String> mcaai$answer(ServerPlayer player, VillagerEntityMCA villager, String msg) {
        if (com.mcaaiexpansion.ai.Player2.waiting()) { // no login here yet: MCA would ask Player2 without one
            com.mcaaiexpansion.ai.Player2.explain(player);
            return Optional.empty();
        }
        java.util.List<java.util.UUID> group = com.mcaaiexpansion.ai.GroupBrain.take(player, msg);
        if (group != null) {
            com.mcaaiexpansion.ai.GroupBrain.answer(player, group, msg);
            return Optional.empty();
        }
        Optional<String> r = Brain.answer(player, villager, msg).map(com.mcaaiexpansion.ai.Emotes::strip); // chat shows no effect tags
        r.ifPresent(text -> com.mcaaiexpansion.ai.Concerns.ownReply(villager.getUUID(), text)); // MCA sends it: known as ours
        return r;
    }
}
