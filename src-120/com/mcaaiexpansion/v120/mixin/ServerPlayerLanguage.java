package com.mcaaiexpansion.v120.mixin;

import net.minecraft.network.protocol.game.ServerboundClientInformationPacket;
import net.minecraft.server.level.ServerPlayer;
import com.mcaaiexpansion.v120.ServerPlayerLanguageAccess;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Minecraft 1.20.1 does not keep a player's language on the server (1.21 has clientInformation()): remember it from the
 * client settings packet, so MCA's keyed lines can be put into words in the player's language.
 */
@Mixin(ServerPlayer.class)
public abstract class ServerPlayerLanguage implements ServerPlayerLanguageAccess {
    @Unique
    private String mcaai$language = "en_us";

    @Inject(method = "updateOptions", at = @At("HEAD"))
    private void mcaai$keepLanguage(ServerboundClientInformationPacket packet, CallbackInfo ci) {
        if (packet.language() != null) {
            this.mcaai$language = packet.language();
        }
    }

    @Override
    public String mcaai$language() {
        return this.mcaai$language;
    }
}
