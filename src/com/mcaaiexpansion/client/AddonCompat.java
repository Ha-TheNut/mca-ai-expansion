package com.mcaaiexpansion.client;

import com.mcaaiexpansion.Platform;
import net.conczin.mca.entity.VillagerLike;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

/**
 * Client-side hand-offs to other MCA addons, by reflection so none of them is needed.
 * Townstead: with its "RPG dialogue" on, MCA's Talk button opens Townstead's scripted dialogue screen. The AI
 * conversation takes the Talk button when the chat AI is set up; otherwise Talk goes to Townstead's dialogue
 * (not MCA's plain one), so neither mod's feature is lost.
 */
public final class AddonCompat {
    /** Is Townstead's RPG dialogue on? Then the AI talk happens inside it (TownsteadDialogueMixin) instead of MCA's menu. */
    public static boolean townsteadRpg() {
        if (!Platform.isModLoaded("townstead")) {
            return false;
        }
        try {
            Class<?> cfg = Class.forName("com.aetherianartificer.townstead.TownsteadConfig");
            return (boolean) cfg.getMethod("isRpgDialogueEnabled").invoke(null);
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean openTownsteadDialogue(VillagerLike<?> villager) {
        if (!Platform.isModLoaded("townstead")) {
            return false;
        }
        try {
            Class<?> cfg = Class.forName("com.aetherianartificer.townstead.TownsteadConfig");
            if (!(boolean) cfg.getMethod("isRpgDialogueEnabled").invoke(null)) {
                return false;
            }
            Class<?> screen = Class.forName("com.aetherianartificer.townstead.client.gui.dialogue.RpgDialogueScreen");
            Object s = screen.getConstructor(VillagerLike.class).newInstance(villager);
            Minecraft.getInstance().setScreen((Screen) s);
            return true;
        } catch (Throwable t) {
            com.mcaaiexpansion.McaAiExpansion.warnOnce("townstead-dialogue", "Could not open Townstead's dialogue", t);
            return false;
        }
    }

    private AddonCompat() {
    }
}
