package com.mcaaiexpansion.v120.mixin;

import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Minecraft 1.20.1 keeps a player's language in a private field (1.21 has clientInformation()). */
@Mixin(ServerPlayer.class)
public interface ServerPlayerLanguage {
    @Accessor("language")
    String mcaai$language();
}
