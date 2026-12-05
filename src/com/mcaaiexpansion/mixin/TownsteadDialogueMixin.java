package com.mcaaiexpansion.mixin;

import com.mcaaiexpansion.ClientConfig;
import com.mcaaiexpansion.client.ClientTalk;
import com.mcaaiexpansion.client.TownsteadTalk;
import net.conczin.mca.entity.VillagerLike;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Townstead's RPG dialogue (the large frame at the bottom, the camera on the speaker) with the AI talk box underneath:
 * what the player types goes to the villager's AI, the player's line shows in the frame while the villager thinks, and
 * the villager's replies type out in the frame one after another. Townstead's click choices are hidden (the player says
 * what they want; other addons' options are reached by asking). Beside the box: a back button (MCA's own menu) and a
 * history button (the conversation so far, above the frame, live). If the server does not do menu talk, the box goes
 * away and Townstead's dialogue is as before. Only when Townstead is installed (@Pseudo).
 * Method names: NeoForge 1.21.1 (Mojang names) and Forge 1.20.1 (SRG names) builds of Townstead.
 */
@Pseudo
@Mixin(targets = "com.aetherianartificer.townstead.client.gui.dialogue.RpgDialogueScreen", remap = false)
public abstract class TownsteadDialogueMixin extends Screen {
    @Shadow(remap = false)
    @Final
    private UUID villagerUUID;

    @Shadow(remap = false)
    @Final
    private VillagerLike<?> villager;

    @Shadow(remap = false)
    public abstract void setIncomingChatLine(Component line);

    @Unique
    private static final int MCAAI_BTN = 16;
    @Unique
    private EditBox mcaai$box;
    @Unique
    private int mcaai$storyWait;
    @Unique
    private boolean mcaai$on, mcaai$refused, mcaai$baseline, mcaai$spoke, mcaai$history, mcaai$waiting, mcaai$noGreeting;
    @Unique
    private int mcaai$serial = -1, mcaai$scroll, mcaai$ticks, mcaai$restUntil, mcaai$pageAt = -1;
    /** The player's own line is in the frame (its pages turn by themselves). */
    @Unique
    private boolean mcaai$own;
    @Unique
    private List<String> mcaai$seen = new ArrayList<>();
    @Unique
    private final ArrayDeque<String> mcaai$queue = new ArrayDeque<>();
    /** The villager line now in the frame (left out of the history panel, which shows what came before it). */
    @Unique
    private String mcaai$current;

    protected TownsteadDialogueMixin(Component title) {
        super(title);
    }

    // ---- opening and closing ----

    @Inject(method = {"init", "m_7856_"}, at = @At("HEAD"), remap = false, require = 0)
    private void mcaai$room(CallbackInfo ci) {
        if (!this.mcaai$on && !this.mcaai$refused && this.mcaai$box == null && ClientConfig.menuTalk()) {
            this.mcaai$on = true;
            TownsteadTalk.takeHeld();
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
        this.mcaai$box = new EditBox(this.font, 20, this.height - 10 - TownsteadTalk.ROOM + 3, this.width - 40 - 2 * (MCAAI_BTN + 2), 14,
                Component.translatable("mca_ai_expansion.talk.box"));
        this.mcaai$box.setMaxLength(com.mcaaiexpansion.net.TalkPayloads.MAX_TEXT);
        this.mcaai$box.setHint(Component.translatable("mca_ai_expansion.talk.hint", this.mcaai$name()).withStyle(ChatFormatting.DARK_GRAY));
        this.mcaai$box.setValue(old);
        this.mcaai$box.setFocused(true);
        this.addWidget(this.mcaai$box); // typing reaches it; Townstead draws itself, so the box is drawn below
        this.setFocused(this.mcaai$box);
        if (!this.mcaai$spoke && !this.mcaai$waiting) {
            this.mcaai$waiting = true; // while the greeting is being written: their name and "..." rather than an empty frame
            this.mcaai$show(Component.literal("..."));
        }
    }

    @Unique
    private Component mcaai$name() {
        return this.villager == null ? Component.literal("") : this.villager.asEntity().getName();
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

    @Inject(method = {"removed", "m_7861_"}, at = @At("HEAD"), remap = false, require = 0)
    private void mcaai$closed(CallbackInfo ci) {
        if (this.mcaai$on) {
            ClientTalk.close();
            com.mcaaiexpansion.Platform.sendToServer(new com.mcaaiexpansion.net.TalkPayloads.Close(this.villagerUUID));
        }
        TownsteadTalk.set(false);
        TownsteadTalk.story = false;
        TownsteadTalk.takeHeld();
    }

    /** A story begins (a persona's lesson): Townstead's own lines and choices from now until it ends. */
    @Inject(method = "onStory", at = @At("HEAD"), remap = false, require = 0)
    private void mcaai$story(CallbackInfo ci) {
        TownsteadTalk.story = true;
    }

    /** MCA's scripted lines (sent twice on opening, silent and spoken): held whole, so Townstead's frame is not reset either. */
    @Inject(method = "setLastPhrase", at = @At("HEAD"), cancellable = true, remap = false, require = 0)
    private void mcaai$holdPhrase(Component line, boolean silent, CallbackInfo ci) {
        if (this.mcaai$on && !TownsteadTalk.ours && !TownsteadTalk.story) {
            if (!silent) {
                TownsteadTalk.hold(line);
            }
            ci.cancel();
        }
    }

    // ---- the conversation ----

    @Unique
    private void mcaai$show(Component line) {
        TownsteadTalk.ours = true;
        try {
            this.setIncomingChatLine(line);
            TownsteadTalk.setName(this, this.mcaai$name()); // after the player's own line, the villager's name again
            TownsteadTalk.typeFromStart(this);
        } finally {
            TownsteadTalk.ours = false;
        }
    }

    @Inject(method = {"tick", "m_86600_"}, at = @At("TAIL"), remap = false, require = 0)
    private void mcaai$tick(CallbackInfo ci) {
        if (!this.mcaai$on) {
            return;
        }
        if (this.mcaai$storyWait > 0) {
            this.mcaai$storyWait--;
        }
        TownsteadTalk.story = TownsteadTalk.storyActive(this);
        if (TownsteadTalk.story) {
            this.mcaai$storyWait = 0;
        }
        TownsteadTalk.story |= this.mcaai$storyWait > 0; // asked for: waiting for its first line
        if (TownsteadTalk.story) {
            return; // Townstead is telling one of its stories (a lesson): its own lines and choices; the talk waits
        }
        TownsteadTalk.hideChoices(this);
        this.mcaai$ticks++;
        if (this.mcaai$box != null && this.villager != null) { // asleep, resting in bed or collapsed: no talking
            boolean asleep = com.mcaaiexpansion.V.asleep(this.villager.asEntity());
            if (asleep == this.mcaai$box.isActive()) {
                this.mcaai$box.setEditable(!asleep);
                this.mcaai$box.active = !asleep;
                this.mcaai$box.setHint(asleep
                        ? Component.translatable("mca_ai_expansion.talk.asleep", this.mcaai$name()).withStyle(ChatFormatting.DARK_GRAY)
                        : Component.translatable("mca_ai_expansion.talk.hint", this.mcaai$name()).withStyle(ChatFormatting.DARK_GRAY));
                if (asleep) {
                    this.mcaai$box.setValue("");
                }
            }
        }
        if (ClientTalk.takeRefused(this.villagerUUID)) {
            ClientTalk.close(); // the server does not do menu talk: Townstead's dialogue as it is
            this.mcaai$refused = true;
            this.mcaai$off();
            Component held = TownsteadTalk.takeHeld();
            if (held != null) {
                this.setIncomingChatLine(held);
            }
            this.init(this.minecraft, this.width, this.height);
            return;
        }
        TownsteadTalk.takeHeld(); // scripted lines (Townstead's, MCA's) are never shown while the villager talks in its own words
        if (!this.mcaai$spoke && this.mcaai$noGreeting && this.mcaai$queue.isEmpty()) {
            // no new greeting (they talked a moment ago): carry on where the talk left off, with the villager's last line
            List<String> sofar = ClientTalk.lines();
            for (int k = sofar.size() - 1; k >= 0; k--) {
                if (sofar.get(k).startsWith("v|")) {
                    this.mcaai$current = sofar.get(k).substring(2);
                    this.mcaai$show(Component.literal(this.mcaai$current));
                    break;
                }
            }
            this.mcaai$spoke = true; // either way: from now on only what the villager says
        }
        // one line at a time: the next waits until the one before is typed out
        if (this.mcaai$own && TownsteadTalk.waitingForPage(this)) {
            if (this.mcaai$pageAt < 0) {
                this.mcaai$pageAt = this.mcaai$ticks + 20; // the player's own long line: its next page after a moment
            } else if (this.mcaai$ticks >= this.mcaai$pageAt) {
                TownsteadTalk.nextPage(this);
                this.mcaai$pageAt = -1;
            }
        }
        if (TownsteadTalk.typing(this)) {
            this.mcaai$restUntil = this.mcaai$ticks + 20; // a line stays a moment after it is typed out, to be read
        }
        if (!this.mcaai$queue.isEmpty() && !TownsteadTalk.typing(this) && this.mcaai$ticks >= this.mcaai$restUntil) {
            this.mcaai$own = false;
            this.mcaai$pageAt = -1;
            this.mcaai$current = this.mcaai$queue.poll();
            this.mcaai$show(Component.literal(this.mcaai$current));
            this.mcaai$spoke = true;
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
        if (this.mcaai$baseline && !ClientTalk.thinking()) {
            this.mcaai$noGreeting = true; // the server is not writing a greeting (talked recently, or greetings off)
        }
        this.mcaai$baseline = false;
        this.mcaai$seen = new ArrayList<>(now);
        // lines that came in together are one reply (what they do and what they say): shown as one, not one after another
        StringBuilder reply = new StringBuilder();
        for (String l : fresh) {
            if (l.startsWith("v|")) {
                reply.append(reply.length() == 0 ? "" : " ").append(l.substring(2));
            }
        }
        if (reply.length() > 0) {
            this.mcaai$queue.add(reply.toString());
        }
    }

    @Unique
    private void mcaai$send() {
        String text = this.mcaai$box.getValue().trim();
        if (text.isEmpty() || ClientTalk.thinking()) {
            return;
        }
        ClientTalk.say(text);
        this.mcaai$box.setValue("");
        this.mcaai$scroll = 0;
        if (this.minecraft != null && this.minecraft.player != null) {
            TownsteadTalk.showOwn(this, this.minecraft.player.getName(), text, this.font); // in the frame while they think
            this.mcaai$own = true;
            this.mcaai$pageAt = -1;
        }
    }

    // ---- drawing: the box, the two buttons, the history above the frame ----

    @Inject(method = {"render", "m_88315_"}, at = @At("HEAD"), remap = false, require = 0)
    private void mcaai$noChoices(GuiGraphics g, int mx, int my, float pt, CallbackInfo ci) {
        if (this.mcaai$on && !TownsteadTalk.story) {
            TownsteadTalk.hideChoices(this); // Townstead shows them again when a line ends: kept away while the box is there
        }
    }

    @Unique
    private int mcaai$backX() {
        return this.width - 20 - 2 * MCAAI_BTN - 2;
    }

    @Unique
    private int mcaai$historyX() {
        return this.width - 20 - MCAAI_BTN;
    }

    @Unique
    private static boolean mcaai$in(double mx, double my, int x, int y) {
        return mx >= x && mx < x + MCAAI_BTN && my >= y && my < y + 14;
    }

    @Unique
    private static void mcaai$button(GuiGraphics g, int x, int y, boolean hover, int dir) {
        g.fill(x, y, x + MCAAI_BTN, y + 14, hover ? 0xE0606060 : 0xC0202020);
        g.renderOutline(x, y, MCAAI_BTN, 14, 0xFFA0A0A0);
        int cx = x + MCAAI_BTN / 2, cy = y + 7;
        for (int i = 0; i < 4; i++) { // a small triangle: 0 = up, 1 = down, 2 = left
            switch (dir) {
                case 0 -> g.fill(cx - i, cy - 2 + i, cx + i + 1, cy - 1 + i, 0xFFFFFFFF);
                case 1 -> g.fill(cx - i, cy + 1 - i, cx + i + 1, cy + 2 - i, 0xFFFFFFFF);
                default -> g.fill(cx - 2 + i, cy - i, cx - 1 + i, cy + i + 1, 0xFFFFFFFF);
            }
        }
    }

    @Inject(method = {"render", "m_88315_"}, at = @At("TAIL"), remap = false, require = 0)
    private void mcaai$draw(GuiGraphics g, int mx, int my, float pt, CallbackInfo ci) {
        if (this.mcaai$box == null || TownsteadTalk.story) {
            return;
        }
        this.mcaai$box.render(g, mx, my, pt);
        int by = this.mcaai$box.getY();
        mcaai$button(g, this.mcaai$backX(), by, mcaai$in(mx, my, this.mcaai$backX(), by), 2);
        mcaai$button(g, this.mcaai$historyX(), by, mcaai$in(mx, my, this.mcaai$historyX(), by), this.mcaai$history ? 1 : 0);
        if (ClientTalk.thinking()) {
            g.drawString(this.font, "...", this.mcaai$box.getX() + this.mcaai$box.getWidth() - 14, by + 3, 0xAAAAAA);
        }
        if (this.mcaai$history) {
            this.mcaai$drawHistory(g);
        } else {
            Component offer = this.mcaai$storyLabel();
            if (offer != null) { // a story of Townstead's waiting for the player: one click starts it
                int[] r = this.mcaai$offerRect(offer);
                boolean over = mx >= r[0] && mx < r[0] + r[2] && my >= r[1] && my < r[1] + r[3];
                g.fill(r[0] - 3, r[1] - 2, r[0] + r[2] + 3, r[1] + r[3], over ? 0xC0806020 : 0xA0302010);
                net.minecraft.resources.ResourceLocation mark = TownsteadTalk.storyMark(this.villager == null ? null : this.villager.asEntity());
                if (mark != null) { // Townstead's own "!" mark, as over the villager's head
                    g.blit(mark, r[0], r[1] - 1, 11, 11, 0, 0, 16, 16, 16, 16);
                    g.drawString(this.font, offer, r[0] + 14, r[1], over ? 0xFFFFE080 : 0xFFFFD040);
                } else {
                    g.drawString(this.font, Component.literal("! ").append(offer), r[0], r[1], over ? 0xFFFFE080 : 0xFFFFD040);
                }
            }
        }
    }

    /** The story button's label: from the villager's side (they asked for a word), not Townstead's player-line choice. */
    @Unique
    private Component mcaai$storyLabel() {
        return TownsteadTalk.storyOffer(this) == null ? null : Component.translatable("mca_ai_expansion.talk.story", this.mcaai$name());
    }

    /** Where the story offer sits: right-aligned just above Townstead's frame (its name tab is on the left). */
    @Unique
    private int[] mcaai$offerRect(Component offer) {
        int w = 14 + this.font.width(offer);
        int frame = TownsteadTalk.frameTop(this);
        int y = (frame < 0 ? this.height / 2 : frame) - 14;
        return new int[]{this.width - 24 - w, y, w, 11};
    }

    @Unique
    private boolean mcaai$paged() {
        return TownsteadTalk.pagedOn(this, this.mcaai$current);
    }

    /** The conversation up to the line in the frame, above the frame, newest at the bottom. */
    @Unique
    private void mcaai$drawHistory(GuiGraphics g) {
        int frame = TownsteadTalk.frameTop(this);
        int bottom = (frame < 0 ? this.height / 2 : frame) - 20; // above Townstead's name tab
        int top = 10, left = 20, right = this.width - 20;
        if (bottom - top < 30) {
            return;
        }
        List<String> lines = new ArrayList<>(ClientTalk.lines());
        // what the frame shows is not repeated: the player's line while they wait, else the villager's line in the frame
        if (!lines.isEmpty()) {
            String last = lines.get(lines.size() - 1);
            if (ClientTalk.thinking() && last.startsWith("y|")) {
                lines.remove(lines.size() - 1);
            } else if (this.mcaai$current != null && !this.mcaai$paged()) {
                // the reply in the frame may be several lines joined: leave out the last lines that make it up
                // (a reply that turned a page is kept: its start is no longer in the frame)
                String joined = "";
                for (int k = lines.size() - 1; k >= 0 && lines.get(k).startsWith("v|"); k--) {
                    joined = joined.isEmpty() ? lines.get(k).substring(2) : lines.get(k).substring(2) + " " + joined;
                    if (joined.equals(this.mcaai$current)) {
                        lines.subList(k, lines.size()).clear();
                        break;
                    }
                }
            }
        }
        String me = this.minecraft != null && this.minecraft.player != null ? this.minecraft.player.getName().getString() : "You";
        String them = this.mcaai$name().getString();
        List<FormattedCharSequence> rows = new ArrayList<>();
        int wrap = right - left - 12;
        for (String l : lines) {
            if (l.length() < 2) {
                continue;
            }
            String text = com.mcaaiexpansion.ai.Emotes.strip(l.substring(2));
            Component c = switch (l.charAt(0)) {
                case 'y' -> Component.literal(me + ": ").withStyle(ChatFormatting.AQUA).append(Component.literal(text).withStyle(ChatFormatting.WHITE));
                case 'v' -> Component.literal(them + ": ").withStyle(ChatFormatting.GOLD).append(Component.literal(text).withStyle(ChatFormatting.WHITE));
                default -> Component.literal(text).withStyle(ChatFormatting.GRAY, ChatFormatting.ITALIC);
            };
            rows.addAll(this.font.split(c, wrap));
        }
        int fit = (bottom - top - 8) / 10;
        int maxScroll = Math.max(0, rows.size() - fit);
        this.mcaai$scroll = Math.max(0, Math.min(this.mcaai$scroll, maxScroll));
        int shown = Math.min(fit, rows.size());
        int h = shown * 10 + 8;
        int y0 = bottom - h;
        g.fill(left, y0, right, bottom, 0xB0000000);
        g.renderOutline(left, y0, right - left, h, 0x80A0A0A0);
        int first = rows.size() - shown - this.mcaai$scroll;
        for (int i = 0; i < shown; i++) {
            g.drawString(this.font, rows.get(first + i), left + 6, y0 + 4 + i * 10, 0xFFFFFF);
        }
        if (rows.isEmpty()) {
            g.drawString(this.font, Component.translatable("mca_ai_expansion.talk.no_history").withStyle(ChatFormatting.GRAY), left + 6, y0 + 4, 0xAAAAAA);
        }
    }

    // ---- input ----

    @Inject(method = {"mouseClicked", "m_6375_"}, at = @At("HEAD"), cancellable = true, remap = false, require = 0)
    private void mcaai$click(double mx, double my, int button, CallbackInfoReturnable<Boolean> cir) {
        if (this.mcaai$box == null || button != 0 || TownsteadTalk.story) {
            return;
        }
        int by = this.mcaai$box.getY();
        Component offer = this.mcaai$history ? null : this.mcaai$storyLabel();
        if (offer != null) {
            int[] r = this.mcaai$offerRect(offer);
            if (mx >= r[0] - 3 && mx < r[0] + r[2] + 3 && my >= r[1] - 2 && my < r[1] + r[3]) {
                TownsteadTalk.story = true; // Townstead's own lines and choices from here until the story ends
                this.mcaai$storyWait = 100;
                TownsteadTalk.startStory(this);
                cir.setReturnValue(true);
                return;
            }
        }
        if (mcaai$in(mx, my, this.mcaai$historyX(), by)) {
            this.mcaai$history = !this.mcaai$history;
            this.mcaai$scroll = 0;
            cir.setReturnValue(true);
        } else if (mcaai$in(mx, my, this.mcaai$backX(), by)) {
            // back to MCA's own menu for this villager (the conversation is kept: Talk again carries on)
            VillagerLike<?> v = this.villager;
            if (this.minecraft != null && v != null) {
                this.minecraft.setScreen(new net.conczin.mca.client.gui.InteractScreen(v));
            }
            cir.setReturnValue(true);
        } else if (this.mcaai$box.isMouseOver(mx, my)) {
            this.mcaai$box.mouseClicked(mx, my, button);
            this.setFocused(this.mcaai$box);
            cir.setReturnValue(true);
        }
    }

    @Unique
    private boolean mcaai$scrolled(double my, double amount) {
        if (!this.mcaai$history || this.mcaai$box == null) {
            return false;
        }
        int frame = TownsteadTalk.frameTop(this);
        if (my > (frame < 0 ? this.height / 2 : frame) - 20) {
            return false; // over the frame: Townstead's own scrolling
        }
        this.mcaai$scroll += amount > 0 ? 3 : -3;
        return true;
    }

    // NeoForge 1.21.1 (two scroll amounts)
    @Inject(method = "mouseScrolled(DDDD)Z", at = @At("HEAD"), cancellable = true, remap = false, require = 0)
    private void mcaai$scroll(double mx, double my, double dx, double dy, CallbackInfoReturnable<Boolean> cir) {
        if (this.mcaai$scrolled(my, dy)) {
            cir.setReturnValue(true);
        }
    }

    // Forge 1.20.1 (one scroll amount)
    @Inject(method = "m_6050_(DDD)Z", at = @At("HEAD"), cancellable = true, remap = false, require = 0)
    private void mcaai$scroll120(double mx, double my, double amount, CallbackInfoReturnable<Boolean> cir) {
        if (this.mcaai$scrolled(my, amount)) {
            cir.setReturnValue(true);
        }
    }

    @Inject(method = {"keyPressed", "m_7933_"}, at = @At("HEAD"), cancellable = true, remap = false, require = 0)
    private void mcaai$keys(int key, int scan, int mods, CallbackInfoReturnable<Boolean> cir) {
        if (this.mcaai$box == null || key == 256 || TownsteadTalk.story) {
            return; // Esc: Townstead closes its dialogue as usual
        }
        boolean empty = this.mcaai$box.getValue().isEmpty();
        if (key == 257 || key == 335) { // Enter: send what was typed; with nothing typed, Townstead's own Enter
            if (empty) {
                return;
            }
            this.mcaai$send();
            cir.setReturnValue(true);
            return;
        }
        if (empty && key == 32) {
            return; // nothing typed: space moves Townstead's text on, as usual
        }
        if (key == 266 || key == 267) { // Page Up / Down: the history
            this.mcaai$history = true;
            this.mcaai$scroll += key == 266 ? 5 : -5;
            cir.setReturnValue(true);
            return;
        }
        this.mcaai$box.setFocused(true);
        this.setFocused(this.mcaai$box);
        this.mcaai$box.keyPressed(key, scan, mods);
        cir.setReturnValue(true); // typing never reaches anything else
    }
}
