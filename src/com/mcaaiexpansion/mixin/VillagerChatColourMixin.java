package com.mcaaiexpansion.mixin;

import com.mcaaiexpansion.ClientConfig;
import net.conczin.mca.client.tts.SpeechManager;
//#if MC>=12100
import net.conczin.mca.network.ClientHandlerImpl;
//#else
//$$ import net.conczin.mca.network.ClientInteractionManagerImpl;
//#endif
import com.mcaaiexpansion.McaNet;
import net.conczin.mca.network.s2c.VillagerMessage;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.TextColor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// Villager lines ("Gerd: ...") look exactly like player chat. Colour the name and the speech (client config) so
// villager talk stands out; parts MCA already coloured keep their colour. Otherwise the same as MCA's handler.
// priority 1100: after other addons (Townstead routes villager lines into its open dialogue screen), then colours the rest
//#if MC>=12100
@Mixin(value = ClientHandlerImpl.class, remap = false, priority = 1100)
//#else
//$$ @Mixin(value = ClientInteractionManagerImpl.class, remap = false, priority = 1100)
//#endif
public abstract class VillagerChatColourMixin {
    @Inject(method = "handleVillagerMessage", at = @At("HEAD"), cancellable = true, remap = false)
    private void mcaai$colourVillagerChat(VillagerMessage msg, CallbackInfo ci) {
        if (!ClientConfig.SPEC.isLoaded() || !ClientConfig.COLOUR_CHAT.get()) {
            return;
        }
        TextColor name = TextColor.fromRgb(ClientConfig.colour(ClientConfig.NAME_COLOUR, 0xFFAA00));
        TextColor speech = TextColor.fromRgb(ClientConfig.colour(ClientConfig.SPEECH_COLOUR, 0xE8DDB5));
        MutableComponent line = McaNet.prefix(msg).copy().withStyle(s -> s.getColor() == null ? s.withColor(name) : s);
        line.append(McaNet.message(msg).copy().withStyle(s -> s.getColor() == null ? s.withColor(speech) : s));
        Minecraft.getInstance().getChatListener().handleSystemMessage(line, false);
        SpeechManager.INSTANCE.onChatMessage(McaNet.message(msg), McaNet.villager(msg));
        ci.cancel();
    }
}
