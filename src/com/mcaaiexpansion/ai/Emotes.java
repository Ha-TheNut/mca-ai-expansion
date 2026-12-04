package com.mcaaiexpansion.ai;

import java.util.regex.Pattern;

/**
 * Townstead's dialogue effects: its RPG dialogue screen plays text wrapped in an emotion tag (<sad>...</sad>) with a
 * matching effect. When Townstead is installed and the player talks face to face, the AI may tag a reply; the tags are
 * taken out everywhere the text is shown as plain text (chat, the talk panel, the history, memory).
 */
public final class Emotes {
    public static final String NAMES = "happy|angry|sad|scared|whisper|yell|frozen|burning|nervous|flirty|mysterious|drunk|sleepy|excited";
    private static final Pattern TAG = Pattern.compile("</?(?:" + NAMES + ")>", Pattern.CASE_INSENSITIVE);

    public static String strip(String s) {
        return s == null || s.indexOf('<') < 0 ? s : TAG.matcher(s).replaceAll("");
    }

    /** May this reply carry tags? (Townstead installed, and the player is in the face-to-face talk) */
    public static boolean offered(net.minecraft.server.level.ServerPlayer p, net.conczin.mca.entity.VillagerEntityMCA v) {
        return com.mcaaiexpansion.Platform.isModLoaded("townstead") && p != null && MenuTalk.talking(p, v);
    }

    public static String prompt() {
        return Prompts.t("addons.emotes", "- For effect, you may wrap the part of a reply where a feeling is strongest in one emotion tag: <happy>, <angry>, <sad>, "
                + "<scared>, <whisper>, <yell>, <frozen>, <burning>, <nervous>, <flirty>, <mysterious>, <drunk>, <sleepy> or <excited>, e.g. "
                + "\"Fine. <angry>But don't come back.</angry>\". Only when the feeling is strong and it truly adds something: at most one tag in a reply, "
                + "and most replies have none.");
    }

    private Emotes() {
    }
}
