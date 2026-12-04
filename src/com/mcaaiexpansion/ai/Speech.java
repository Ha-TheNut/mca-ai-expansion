package com.mcaaiexpansion.ai;

import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.network.s2c.VillagerMessage;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

/**
 * A villager says something to everyone within 20 blocks. MCA's own sendChatToAllAround only reaches players the
 * villager can SEE, so a villager behind a wall or a door could answer but nobody heard it. Same format as MCA
 * (white close up, grey further away). Everything the expansion says goes through here, so the copy of MCA's own
 * lines into the talk menu (Mirror) knows these are already in the conversation.
 */
public final class Speech {
    private static final ThreadLocal<Boolean> OURS = new ThreadLocal<>();

    /** Is the expansion sending this villager line (server thread)? */
    public static boolean ours() {
        return Boolean.TRUE.equals(OURS.get());
    }

    /** Townstead's emotion tags never show in chat (only its dialogue screen plays them). */
    private static Component clean(Component text) {
        String s = text.getString();
        return s.indexOf('<') < 0 ? text : Component.literal(Emotes.strip(s)).withStyle(text.getStyle());
    }

    public static void say(VillagerEntityMCA v, Component text) {
        if (!(v.level() instanceof ServerLevel level)) {
            return;
        }
        text = clean(text);
        boolean baby = Ages.babbles(v);
        String babble = baby ? (Ages.isBabble(v, text.getString()) ? text.getString() : Ages.babble(v, text.getString())) : null;
        OURS.set(true);
        try {
            boolean spoke = false;
            for (ServerPlayer p : level.players()) {
                float d = p.distanceTo(v);
                if (d <= 20.0F || d <= 48.0F && ChatRouting.talkingWith(p, v)) { // the person it is talking with always hears the answer
                    ChatFormatting colour = d <= 10.0F ? ChatFormatting.WHITE : ChatFormatting.GRAY;
                    if (baby) {
                        raw(v, Component.literal(babble).withStyle(colour), p);
                        spoke = true;
                    } else {
                        v.sendChatMessage(text.copy().withStyle(colour), p);
                    }
                }
            }
            if (spoke) {
                v.playSpeechEffect();
            }
        } finally {
            OURS.remove();
        }
    }

    /** A line for one player (server thread). */
    public static void tell(VillagerEntityMCA v, Component text, ServerPlayer p) {
        text = clean(text);
        OURS.set(true);
        try {
            if (Ages.babbles(v)) {
                String s = text.getString();
                raw(v, Component.literal(Ages.isBabble(v, s) ? s : Ages.babble(v, s)).withStyle(ChatFormatting.WHITE), p);
                v.playSpeechEffect();
            } else {
                v.sendChatMessage(text.copy(), p);
            }
        } finally {
            OURS.remove();
        }
    }

    /** MCA's chat line without MCA turning it into new baby words (babble is already babble). */
    private static void raw(VillagerEntityMCA v, Component text, ServerPlayer p) {
        Component prefix = Component.literal(net.conczin.mca.Config.getInstance().villagerChatPrefix).append(v.getDisplayName()).append(": ");
        com.mcaaiexpansion.McaNet.send(com.mcaaiexpansion.McaNet.line(prefix, text, v.getUUID()), p);
    }

    private Speech() {
    }
}
