package com.mcaaiexpansion.mixin;

import com.mcaaiexpansion.ClientConfig;
import com.mcaaiexpansion.client.ClientTalk;
import com.mcaaiexpansion.client.TownsteadTalk;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Townstead's RPG dialogue (the large frame at the bottom, the camera on the speaker) gets the AI talk box underneath:
 * what the player types goes to the villager's AI, and its replies play in Townstead's frame with Townstead's own
 * typewriter, log and voice. Townstead's choices (and other addons' options) stay as they are. If the server does not
 * do menu talk, the box goes away and Townstead's dialogue is as before. Only when Townstead is installed (@Pseudo).
 * Method names: NeoForge 1.21.1 (Mojang names) and Forge 1.20.1 (SRG names) builds of Townstead.
 */
@Pseudo
@Mixin(targets = "com.aetherianartificer.townstead.client.gui.dialogue.RpgDialogueScreen", remap = false)
public abstract class TownsteadDialogueMixin extends Screen {
    @Shadow(remap = false)
    @org.spongepowered.asm.mixin.Final
    private UUID villagerUUID;

    @Shadow(remap = false)
    public abstract void setIncomingChatLine(Component line);

    @Shadow(remap = false)
    public abstract void setLastPhrase(Component line, boolean silent);

    @Unique
    private EditBox mcaai$box;
    @Unique
    private boolean mcaai$on;
    @Unique
    private boolean mcaai$refused;
    @Unique
    private int mcaai$serial = -1;
    @Unique
    private boolean mcaai$baseline;
    @Unique
    private List<String> mcaai$seen = new ArrayList<>();
    @Unique
    private final java.util.ArrayDeque<String> mcaai$queue = new java.util.ArrayDeque<>();
    /** Townstead's (MCA's) scripted line, held back while the AI greets instead; shown if no AI line comes. */
    @Unique
    private Component mcaai$held;
    @Unique
    private boolean mcaai$heldSilent, mcaai$spoke, mcaai$releasing;
    @Unique
    private static final int MCAAI_ARROW = 16;

    protected TownsteadDialogueMixin(Component title) {
        super(title);
    }

    @Inject(method = {"init", "m_7856_"}, at = @At("HEAD"), remap = false, require = 0)
    private void mcaai$room(CallbackInfo ci) {
        if (!this.mcaai$on && !this.mcaai$refused && this.mcaai$box == null && ClientConfig.menuTalk()) {
            this.mcaai$on = true;
            ClientTalk.open(this.villagerUUID);
            this.mcaai$baseline = true; // the first history is the conversation so far: not replayed
        }
        TownsteadTalk.set(this.mcaai$on); // before Townstead lays out its frame
    }

    @Inject(method = {"init", "m_7856_"}, at = @At("TAIL"), remap = false, require = 0)
    private void mcaai$addBox(CallbackInfo ci) {
        if (!this.mcaai$on) {
            return;
        }
        String old = this.mcaai$box == null ? "" : this.mcaai$box.getValue();
        this.mcaai$box = new EditBox(this.font, 20, this.height - 10 - TownsteadTalk.ROOM + 3, this.width - 40 - MCAAI_ARROW - 2, 14,
                Component.translatable("mca_ai_expansion.talk.box"));
        this.mcaai$box.setMaxLength(com.mcaaiexpansion.net.TalkPayloads.MAX_TEXT);
        this.mcaai$box.setHint(Component.translatable("mca_ai_expansion.talk.hint", this.mcaai$name()).withStyle(ChatFormatting.DARK_GRAY));
        this.mcaai$box.setValue(old);
        this.mcaai$box.setFocused(true);
        this.addWidget(this.mcaai$box); // typing reaches it; Townstead draws itself, so the box is drawn below
        this.setFocused(this.mcaai$box);
    }

    @Unique
    private Component mcaai$name() {
        if (this.minecraft != null && this.minecraft.level != null) {
            for (net.minecraft.world.entity.Entity e : this.minecraft.level.entitiesForRendering()) {
                if (e.getUUID().equals(this.villagerUUID)) {
                    return e.getName();
                }
            }
        }
        return Component.literal("");
    }

    @Unique
    private void mcaai$off() {
        if (this.mcaai$box != null) {
            this.removeWidget(this.mcaai$box);
            this.mcaai$box = null;
        }
        this.mcaai$on = false;
        TownsteadTalk.set(false);
    }

    @Inject(method = {"tick", "m_86600_"}, at = @At("TAIL"), remap = false, require = 0)
    private void mcaai$tick(CallbackInfo ci) {
        if (!this.mcaai$on) {
            return;
        }
        TownsteadTalk.hideChoices(this);
        if (this.mcaai$held != null && (this.mcaai$spoke || this.mcaai$serial >= 0 && !ClientTalk.thinking() && this.mcaai$queue.isEmpty())) {
            if (!this.mcaai$spoke) { // no AI greeting is coming: the scripted line after all
                this.mcaai$releasing = true;
                try {
                    this.setLastPhrase(this.mcaai$held, this.mcaai$heldSilent);
                } finally {
                    this.mcaai$releasing = false;
                }
            }
            this.mcaai$held = null;
        }
        // one line at a time: the next waits until Townstead has typed out the one before (its greeting, or ours)
        if (!this.mcaai$queue.isEmpty() && !TownsteadTalk.typing(this)) {
            this.setIncomingChatLine(Component.literal(this.mcaai$queue.poll()));
            TownsteadTalk.typeFromStart(this);
            this.mcaai$spoke = true;
        }
        if (ClientTalk.takeRefused(this.villagerUUID)) {
            ClientTalk.close(); // the server does not do menu talk: Townstead's dialogue as it is
            this.mcaai$refused = true;
            this.mcaai$off();
            this.init(this.minecraft, this.width, this.height);
            return;
        }
        if (ClientTalk.serial() == this.mcaai$serial) {
            return;
        }
        this.mcaai$serial = ClientTalk.serial();
        List<String> now = ClientTalk.lines();
        List<String> fresh = new ArrayList<>();
        if (!this.mcaai$baseline) {
            int from = 0;
            if (!this.mcaai$seen.isEmpty()) {
                int at = now.lastIndexOf(this.mcaai$seen.get(this.mcaai$seen.size() - 1));
                from = at < 0 ? Math.max(0, now.size() - 1) : at + 1;
            }
            fresh.addAll(now.subList(Math.min(from, now.size()), now.size()));
        }
        this.mcaai$baseline = false;
        this.mcaai$seen = new ArrayList<>(now);
        for (String l : fresh) {
            if (l.startsWith("v|")) {
                this.mcaai$queue.add(l.substring(2));
            } else if (l.startsWith("y|")) {
                TownsteadTalk.logPlayer(this, l.substring(2)); // the player's side of the talk, in Townstead's log
            }
        }
    }

    @Inject(method = {"render", "m_88315_"}, at = @At("HEAD"), remap = false, require = 0)
    private void mcaai$noChoices(GuiGraphics g, int mx, int my, float pt, CallbackInfo ci) {
        if (this.mcaai$on) {
            TownsteadTalk.hideChoices(this); // Townstead shows them again when a line ends: kept away while the box is there
        }
    }

    @Inject(method = {"render", "m_88315_"}, at = @At("TAIL"), remap = false, require = 0)
    private void mcaai$drawBox(GuiGraphics g, int mx, int my, float pt, CallbackInfo ci) {
        if (this.mcaai$box == null) {
            return;
        }
        this.mcaai$box.render(g, mx, my, pt);
        // the arrow: opens Townstead's log of the conversation so far above the box
        int ax = this.width - 20 - MCAAI_ARROW, ay = this.mcaai$box.getY();
        boolean hover = mx >= ax && mx < ax + MCAAI_ARROW && my >= ay && my < ay + 14;
        g.fill(ax, ay, ax + MCAAI_ARROW, ay + 14, hover ? 0xC0505050 : 0xA0000000);
        g.drawCenteredString(this.font, TownsteadTalk.logOpen(this) ? "▼" : "▲", ax + MCAAI_ARROW / 2, ay + 3, 0xFFFFFF);
        if (ClientTalk.thinking()) {
            g.drawString(this.font, "...", this.width - 36, this.mcaai$box.getY() + 3, 0xAAAAAA);
        }
    }

    @Inject(method = {"mouseClicked", "m_6375_"}, at = @At("HEAD"), cancellable = true, remap = false, require = 0)
    private void mcaai$arrow(double mx, double my, int button, CallbackInfoReturnable<Boolean> cir) {
        if (this.mcaai$box == null || button != 0) {
            return;
        }
        int ax = this.width - 20 - MCAAI_ARROW, ay = this.mcaai$box.getY();
        if (mx >= ax && mx < ax + MCAAI_ARROW && my >= ay && my < ay + 14) {
            TownsteadTalk.toggleLog(this);
            cir.setReturnValue(true);
        } else if (this.mcaai$box.isMouseOver(mx, my)) {
            this.mcaai$box.mouseClicked(mx, my, button);
            this.setFocused(this.mcaai$box);
            cir.setReturnValue(true);
        }
    }

    @Inject(method = "setLastPhrase", at = @At("HEAD"), cancellable = true, remap = false, require = 0)
    private void mcaai$holdScripted(Component line, boolean silent, CallbackInfo ci) {
        if (this.mcaai$on && !this.mcaai$releasing && !this.mcaai$spoke && this.mcaai$held == null) {
            this.mcaai$held = line; // the AI greets instead; shown later only if it does not
            this.mcaai$heldSilent = silent;
            ci.cancel();
        } else if (this.mcaai$on && !this.mcaai$releasing && this.mcaai$spoke) {
            ci.cancel(); // once the AI talks, MCA's scripted lines would talk over it
        }
    }

    @Inject(method = {"keyPressed", "m_7933_"}, at = @At("HEAD"), cancellable = true, remap = false, require = 0)
    private void mcaai$keys(int key, int scan, int mods, CallbackInfoReturnable<Boolean> cir) {
        if (this.mcaai$box == null || key == 256) {
            return; // Esc: Townstead closes its dialogue as usual
        }
        boolean empty = this.mcaai$box.getValue().isEmpty();
        if (key == 257 || key == 335) { // Enter: send what was typed; with nothing typed, Townstead's own Enter
            if (empty) {
                return;
            }
            if (!ClientTalk.thinking()) {
                ClientTalk.say(this.mcaai$box.getValue().trim());
                this.mcaai$box.setValue("");
            }
            cir.setReturnValue(true);
            return;
        }
        if (empty && key == 32) {
            return; // nothing typed: space moves Townstead's text on, as usual
        }
        this.mcaai$box.setFocused(true);
        this.setFocused(this.mcaai$box);
        this.mcaai$box.keyPressed(key, scan, mods);
        cir.setReturnValue(true); // typing never reaches anything else
    }

    @Inject(method = {"removed", "m_7861_"}, at = @At("HEAD"), remap = false, require = 0)
    private void mcaai$closed(CallbackInfo ci) {
        if (this.mcaai$on) {
            ClientTalk.close();
            com.mcaaiexpansion.Platform.sendToServer(new com.mcaaiexpansion.net.TalkPayloads.Close(this.villagerUUID));
        }
        TownsteadTalk.set(false);
    }
}
