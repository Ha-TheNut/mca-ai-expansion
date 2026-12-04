package com.mcaaiexpansion.mixin;

import com.mcaaiexpansion.client.TownsteadTalk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// Townstead's dialogue frame sits at the bottom of the screen; with the AI talk box under it, it moves up to make room
// (its choices are placed from the frame, so they follow). Only when Townstead is installed (@Pseudo).
@Pseudo
@Mixin(targets = "com.aetherianartificer.townstead.client.gui.dialogue.DialogueBox", remap = false)
public abstract class TownsteadDialogueBoxMixin {
    @Shadow(remap = false)
    private int y;

    @Inject(method = "layout", at = @At("RETURN"), remap = false, require = 0)
    private void mcaai$roomForTalk(int width, int height, CallbackInfo ci) {
        if (TownsteadTalk.room()) {
            this.y -= TownsteadTalk.ROOM;
        }
    }
}
