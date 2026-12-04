package com.mcaaiexpansion.mixin;

import com.mcaaiexpansion.ChatMemoryStore;
import com.mcaaiexpansion.Config;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.ai.chatAI.OpenAIChatAI;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyConstant;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Optional;

// MCA keeps each villager's recent conversation only in RAM: about 768 characters, wiped after 45 minutes without
// talking and by every restart. Keep memory.characters, forget after memory.forgetAfterDays of world time, and save
// it with the world (ChatMemoryStore). Used when MCA's own chat AI answers; the smart brain does the same itself.
// MCA 7.7 only: MCA 7.8 keeps its own kind of memory, and the mod keeps a separate one (ChatMemory).
@Mixin(value = OpenAIChatAI.class, remap = false)
public abstract class ChatMemoryMixin {
    @ModifyConstant(method = "answer", constant = @Constant(longValue = 54000L), remap = false, require = 0)
    private long mcaai$forgetAfter(long original) {
        return 24000L * Config.get(Config.MEMORY_DAYS::get, 7);
    }

    @ModifyConstant(method = "answer", constant = @Constant(intValue = 768), remap = false, require = 0)
    private int mcaai$memorySize(int original) {
        return Config.get(Config.MEMORY_CHARS::get, 4000);
    }

    @Inject(method = "answer", at = @At("HEAD"), remap = false, require = 0)
    private void mcaai$load(ServerPlayer player, VillagerEntityMCA villager, String msg,
                            CallbackInfoReturnable<Optional<String>> cir) {
        ChatMemoryStore.load(player.server);
    }

    @Inject(method = "answer", at = @At("RETURN"), remap = false, require = 0)
    private void mcaai$save(ServerPlayer player, VillagerEntityMCA villager, String msg,
                            CallbackInfoReturnable<Optional<String>> cir) {
        ChatMemoryStore.save(player.server);
    }
}
