package com.mcaaiexpansion.mixin;

import com.mcaaiexpansion.ClientConfig;
import com.mcaaiexpansion.client.ClientTalk;
import net.conczin.mca.client.gui.AbstractDynamicScreen;
import net.conczin.mca.client.gui.InteractScreen;
//#if MC>=12100
import net.conczin.mca.client.gui.MCAButton;
//#else
//$$ import net.conczin.mca.client.gui.Button;
//#endif
import net.conczin.mca.entity.VillagerLike;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.ArrayList;
import java.util.List;

/**
 * Talking inside MCA's menu. The first screen stays MCA's (Talk, Interact, Trade, Family Tree). Talk no longer starts
 * MCA's scripted dialogue: the speech box shows the conversation with this villager (the same one as in chat), and
 * under the line, instead of fixed answers, a box to type in. The villager's answers appear in the box, not in chat.
 * MCA's own prompts that need a choice (confirm a child, hire for how long...) still show as MCA draws them.
 */
// priority 900: runs before other addons that also take the Talk button (Townstead), so the AI conversation wins
// when it is available; otherwise Talk is handed back to them (AddonCompat).
@Mixin(value = InteractScreen.class, remap = false, priority = 900)
public abstract class InteractScreenTalkMixin extends AbstractDynamicScreen {
    @Shadow
    @Final
    private VillagerLike<?> villager;
    @Shadow
    private List<FormattedCharSequence> dialogQuestionText;

    @Unique
    private boolean mcaai$talk;
    @Unique
    private EditBox mcaai$box;
    @Unique
    private int mcaai$scroll;
    @Unique
    private String mcaai$payId;

    @Unique
    private static final int MCAAI_ROWS = 12; // page size for Page Up / Page Down
    @Unique
    private static final int MCAAI_HALF = 115; // narrowest half width (MCA's own box)

    /** Half width of the talk panel: wider on big screens, never over MCA's labels on the left. */
    @Unique
    private int mcaai$half() {
        return Math.max(MCAAI_HALF, Math.min(170, this.width / 2 - 135));
    }

    /** The text box sits low, just above the hotbar, health and armour, so the conversation gets the screen above it. */
    @Unique
    private int mcaai$boxY() {
        return Math.max(this.height / 2 - 35, this.height - 68);
    }

    protected InteractScreenTalkMixin(Component title) {
        super(title);
    }

    @Inject(method = "buttonPressed", at = @At("HEAD"), cancellable = true, remap = false)
    //#if MC>=12100
    private void mcaai$talkButton(MCAButton button, CallbackInfo ci) {
    //#else
    //$$ private void mcaai$talkButton(Button button, CallbackInfo ci) {
    //#endif
        if (!"gui.button.talk".equals(button.identifier()) || !ClientConfig.menuTalk()) {
            return;
        }
        if (com.mcaaiexpansion.client.AddonCompat.townsteadRpg()) {
            return; // Townstead opens its RPG dialogue; the AI talk box is added to it there (TownsteadDialogueMixin)
        }
        ci.cancel();
        this.clearWidgets();
        this.dialogQuestionText = null;
        this.mcaai$talk = true;
        this.mcaai$scroll = 0;
        this.mcaai$box = new EditBox(this.font, this.width / 2 - mcaai$half() + 5, mcaai$boxY(), mcaai$half() * 2 - 10, 14,
                Component.translatable("mca_ai_expansion.talk.box"));
        this.mcaai$box.setMaxLength(com.mcaaiexpansion.net.TalkPayloads.MAX_TEXT);
        this.mcaai$box.setHint(Component.translatable("mca_ai_expansion.talk.hint", this.villager.asEntity().getName()).withStyle(ChatFormatting.DARK_GRAY));
        this.addRenderableWidget(this.mcaai$box);
        this.setFocused(this.mcaai$box);
        ClientTalk.open(this.villager.asEntity().getUUID());
    }

    @Unique
    private void mcaai$stop(boolean backToMenu) {
        if (!this.mcaai$talk) {
            return;
        }
        this.mcaai$talk = false;
        if (this.mcaai$box != null) {
            this.removeWidget(this.mcaai$box);
            this.mcaai$box = null;
        }
        ClientTalk.close();
        com.mcaaiexpansion.Platform.sendToServer(new com.mcaaiexpansion.net.TalkPayloads.Close(this.villager.asEntity().getUUID()));
        if (backToMenu) {
            this.setLayout("main");
        }
    }

    /** A sleeping villager: MCA's buttons are greyed out (back when it wakes). */
    @Inject(method = "drawTextPopups", at = @At("HEAD"), remap = false)
    private void mcaai$sleepGate(GuiGraphics g, CallbackInfo ci) {
        if (!this.mcaai$talk) {
            com.mcaaiexpansion.client.SleepGate.apply(this.children(), com.mcaaiexpansion.V.asleep(this.villager.asEntity()));
        }
    }

    @Inject(method = "drawTextPopups", at = @At("TAIL"), remap = false)
    private void mcaai$drawTalk(GuiGraphics g, CallbackInfo ci) {
        if (!this.mcaai$talk) {
            return;
        }
        if (ClientTalk.takeRefused(this.villager.asEntity().getUUID())) {
            // the server does not do menu talk: another addon's dialogue (Townstead's), else MCA's own, as before
            this.mcaai$stop(false);
            if (com.mcaaiexpansion.client.AddonCompat.openTownsteadDialogue(this.villager)) {
                return;
            }
            com.mcaaiexpansion.McaNet.openMcaDialogue(this.villager.asEntity().getUUID());
            return;
        }
        int half = mcaai$half();
        int wrap = half * 2 - 12;
        Component name = this.villager.asEntity().getName();
        List<FormattedCharSequence> rows = new ArrayList<>();
        for (String line : ClientTalk.plainLines()) {
            if (line.length() < 2) {
                continue;
            }
            String text = line.substring(2);
            Component c = switch (line.charAt(0)) {
                case 'y' -> Component.translatable("mca_ai_expansion.talk.you").withStyle(ChatFormatting.GRAY)
                        .append(Component.literal(text).withStyle(s -> s.withColor(0xCFCFCF)));
                case 'v' -> name.copy().append(": ").withStyle(ChatFormatting.GOLD).append(Component.literal(text).withStyle(ChatFormatting.WHITE));
                default -> Component.literal(text).withStyle(ChatFormatting.GRAY, ChatFormatting.ITALIC);
            };
            rows.addAll(this.font.split(c, wrap));
        }
        if (ClientTalk.thinking()) {
            int dots = (int) (System.currentTimeMillis() / 400 % 3) + 1;
            rows.add(name.copy().append(": " + ".".repeat(dots)).withStyle(ChatFormatting.GOLD).getVisualOrderText());
        } else if (rows.isEmpty()) {
            rows.add(Component.translatable("mca_ai_expansion.talk.empty", name).withStyle(ChatFormatting.GRAY, ChatFormatting.ITALIC).getVisualOrderText());
        }
        String[] offer = ClientTalk.offer();
        int boxY = mcaai$boxY();
        int lineY = boxY - 5;
        int bottomRow = lineY - 12; // y of the newest row
        int room = Math.max(3, (bottomRow - 10) / 10 + 1 - (offer == null ? 0 : 2)); // rows that fit from the top of the screen
        int visible = Math.min(rows.size(), room);
        this.mcaai$scroll = Math.max(0, Math.min(this.mcaai$scroll, rows.size() - visible));
        int first = rows.size() - visible - this.mcaai$scroll;
        int x0 = this.width / 2 - half;
        int x1 = this.width / 2 + half;
        int top = bottomRow - (visible - 1) * 10;
        int panelTop = top - 5 - (offer == null ? 0 : 18);
        g.fill(x0, panelTop, x1, boxY + 19, 1996488704); // MCA's own panel colour
        for (int i = 0; i < visible; i++) {
            g.drawString(this.font, rows.get(first + i), x0 + 6, top + i * 10, -1);
        }
        if (first > 0) {
            g.drawString(this.font, "▲", x1 - 10, top, 0xAAAAAA);
        }
        if (this.mcaai$scroll > 0) {
            g.drawString(this.font, "▼", x1 - 10, bottomRow, 0xAAAAAA);
        }
        g.hLine(x0 + 6, x1 - 6, lineY, -1426063361);
        this.mcaai$payId = null;
        if (offer != null) {
            // the guard's price: one click pays it from your pockets
            Component pay = switch (offer[1]) {
                case "trade" -> Component.translatable("mca_ai_expansion.offer.button.trade", offer[2], offer[3]);
                case "build" -> offer[2].startsWith("paid:") ? Component.translatable("mca_ai_expansion.offer.button.build.paid", offer[3], offer[2].substring(5))
                        : Component.translatable("mca_ai_expansion.offer.button.build", offer[2], offer[3]);
                case "work" -> offer[2].isEmpty() ? Component.translatable("mca_ai_expansion.offer.button.favour", offer[3], offer[4])
                        : offer[2].startsWith("paid:") ? Component.translatable("mca_ai_expansion.offer.button.work.paid", offer[3], offer[4], offer[2].substring(5))
                        : Component.translatable("mca_ai_expansion.offer.button.work", offer[2], offer[3], offer[4]);
                default -> Component.translatable("mca_ai_expansion.offer.button", offer[2], offer[3]);
            };
            int w = this.font.width(pay);
            int px = this.width / 2 - w / 2, py = panelTop + 5;
            boolean hover = this.hoveringOver(px - 4, py - 2, w + 8, 12);
            g.fill(px - 4, py - 3, px + w + 4, py + 10, hover ? 0xAA2E7D32 : 0x88205020);
            g.drawString(this.font, pay, px, py, hover ? 0xFFFFFF : 0xB8F5B8);
            if (hover) {
                this.mcaai$payId = offer[0];
            }
        }
    }

    @Inject(method = "mouseClicked", at = @At("HEAD"), cancellable = true, remap = true)
    private void mcaai$payClick(double x, double y, int button, CallbackInfoReturnable<Boolean> cir) {
        if (this.mcaai$talk && button == 0 && this.mcaai$payId != null) {
            ClientTalk.pay(this.mcaai$payId);
            this.mcaai$payId = null;
            cir.setReturnValue(true);
        }
    }

    @Inject(method = "keyPressed", at = @At("HEAD"), cancellable = true, remap = true)
    private void mcaai$keys(int key, int scan, int mods, CallbackInfoReturnable<Boolean> cir) {
        if (!this.mcaai$talk || this.mcaai$box == null) {
            return;
        }
        this.mcaai$box.setFocused(true);
        if (key == 256) { // Esc: back to MCA's first screen
            this.mcaai$stop(true);
        } else if (key == 257 || key == 335) { // Enter
            if (!ClientTalk.thinking() && !this.mcaai$box.getValue().isBlank()) {
                ClientTalk.say(this.mcaai$box.getValue().trim());
                this.mcaai$box.setValue("");
                this.mcaai$scroll = 0;
            }
        } else if (key == 266) { // Page Up
            this.mcaai$scroll += MCAAI_ROWS - 2;
        } else if (key == 267) { // Page Down
            this.mcaai$scroll = Math.max(0, this.mcaai$scroll - (MCAAI_ROWS - 2));
        } else {
            this.mcaai$box.keyPressed(key, scan, mods);
        }
        cir.setReturnValue(true); // typing never reaches anything else (no inventory key, no hotbar keys)
    }

    @Override
    public boolean charTyped(char c, int mods) {
        if (this.mcaai$talk && this.mcaai$box != null) {
            this.mcaai$box.setFocused(true);
            return this.mcaai$box.charTyped(c, mods);
        }
        return super.charTyped(c, mods);
    }

    @Inject(method = "mouseScrolled", at = @At("HEAD"), cancellable = true, remap = true)
    private void mcaai$scroll(double x, double y, double dx, double dy, CallbackInfoReturnable<Boolean> cir) {
        if (this.mcaai$talk) {
            this.mcaai$scroll = Math.max(0, this.mcaai$scroll + (dy > 0 ? 1 : dy < 0 ? -1 : 0));
            cir.setReturnValue(true);
        }
    }

    /** MCA prompts that need a choice (a custom the villager started) are drawn by MCA: leave talk mode for them. */
    @Inject(method = "setDialogue", at = @At("HEAD"), remap = false)
    private void mcaai$mcaPrompt(String dialogue, List<String> answers, CallbackInfo ci) {
        if (this.mcaai$talk && answers != null && !answers.isEmpty()) {
            this.mcaai$stop(false);
        }
    }

    /** MCA's own lines while talking (the result of a custom): into the conversation instead of MCA's box. */
    @Inject(method = "setLastPhrase", at = @At("HEAD"), cancellable = true, remap = false)
    //#if MC>=12100
    private void mcaai$mcaLine(Component text, boolean silent, CallbackInfo ci) {
    //#else
    //$$ private void mcaai$mcaLine(net.minecraft.network.chat.MutableComponent text, boolean silent, CallbackInfo ci) {
    //#endif
        if (this.mcaai$talk) {
            ClientTalk.addLocal("v|" + this.villager.transformMessage(text.copy()).getString());
            ci.cancel();
        }
    }

    /** A resize rebuilds MCA's screen: talk ends there (press Talk again). */
    @Inject(method = "init", at = @At("TAIL"), remap = true)
    private void mcaai$resized(CallbackInfo ci) {
        if (this.mcaai$talk) {
            this.mcaai$box = null; // already removed by the rebuild
            this.mcaai$talk = false;
            ClientTalk.close();
        }
    }

    @Override
    public void removed() {
        this.mcaai$stop(false);
        super.removed();
    }
}
