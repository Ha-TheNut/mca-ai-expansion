package com.mcaaiexpansion.mixin;

import com.mcaaiexpansion.client.TownsteadTalk;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// Townstead's dialogue frame while the AI talk box is under it (only when Townstead is installed, @Pseudo):
// - it moves up to make room for the box (its choices are placed from the frame, so they follow);
// - lines we did not put there (Townstead's and MCA's scripted greetings) are held back, so they do not show for a moment
//   before the AI's own greeting (TownsteadDialogueMixin shows a held line after all if no AI line comes);
// - the blinking "next" marker is left out: the talk moves on by itself.
@Pseudo
@Mixin(targets = "com.aetherianartificer.townstead.client.gui.dialogue.DialogueBox", remap = false)
public abstract class TownsteadDialogueBoxMixin {
    @Shadow(remap = false)
    private int y;

    @Shadow(remap = false)
    private int height;

    @Inject(method = "layout", at = @At("RETURN"), remap = false, require = 0)
    private void mcaai$roomForTalk(int screenWidth, int screenHeight, CallbackInfo ci) {
        if (TownsteadTalk.room()) {
            int taller = screenHeight * 7 / 100; // a little taller, so most replies fit without turning a page
            this.height += taller;
            this.y -= TownsteadTalk.ROOM + taller;
        }
    }

    @Inject(method = "setText", at = @At("HEAD"), cancellable = true, remap = false, require = 0)
    private void mcaai$holdScripted(Component text, Font font, CallbackInfo ci) {
        com.mcaaiexpansion.McaAiExpansion.LOG.info("[talk-ui] frame text (room={}, ours={}): {}", TownsteadTalk.room(), TownsteadTalk.ours, text.getString());
        if (TownsteadTalk.room() && !TownsteadTalk.ours) {
            TownsteadTalk.hold(text);
            ci.cancel();
        }
    }

    @Inject(method = "renderIndicator", at = @At("HEAD"), cancellable = true, remap = false, require = 0)
    private void mcaai$noNextMarker(GuiGraphics g, Font font, float alpha, CallbackInfo ci) {
        if (TownsteadTalk.room() && !TownsteadTalk.morePages(this)) {
            ci.cancel(); // only when there is a next page to turn to
        }
    }
}
