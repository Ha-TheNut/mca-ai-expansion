package com.mcaaiexpansion.ai;

import com.mcaaiexpansion.Config;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.ai.relationship.AgeState;
import net.conczin.mca.resources.API;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * How old a villager is decides how it talks. Babies never use the AI: whatever reaches them, they answer with MCA's own
 * baby words, the same as when you interact with them. Toddlers and children talk like children and can only play,
 * follow, eat and ask for food.
 */
public final class Ages {
    /** What a child may still do: play (follow, run about), eat, and small things. */
    static final Set<String> CHILD_TOOLS = Set.of("follow", "lead_to", "stay_here", "move_freely", "go_home", "end_conversation", "eat", "give_item", "pick_up",
            "feel", "look_around", "find_person", "give_quest", "end_quest", "check_self", "stand_up", "claim_bed", "mca_action");

    /** The last babble each baby said, so it is not turned into different babble on the way to chat. */
    private static final Map<UUID, String> LAST = new ConcurrentHashMap<>();

    static boolean enabled() {
        return Config.get(Config.AGE_SPEECH::get, true);
    }

    /** A baby: no words yet, and no AI. */
    public static boolean babbles(VillagerEntityMCA v) {
        return enabled() && v.isToYoungToSpeak();
    }

    /** A toddler or child: talks and acts like one. */
    public static boolean child(VillagerEntityMCA v) {
        AgeState a = v.getAgeState();
        return enabled() && (a == AgeState.TODDLER || a == AgeState.CHILD);
    }

    /** Baby words as long as what was said to it, the way MCA makes them. Server thread (MCA's random is not thread safe). */
    static String babble(VillagerEntityMCA v, String basis) {
        String b = basis == null ? "" : basis.trim();
        int words = b.isEmpty() ? 2 : Math.max(1, Math.min(6, b.split("\\s+").length));
        String s = API.getRandomSentence("baby", words).trim();
        if (s.isEmpty()) {
            s = "gaga";
        }
        s = Character.toUpperCase(s.charAt(0)) + s.substring(1);
        char end = b.isEmpty() ? '!' : b.charAt(b.length() - 1);
        s += end == '?' || end == '.' ? String.valueOf(end) : "!";
        LAST.put(v.getUUID(), s);
        return s;
    }

    /** Already babble from babble()? Then it goes out as it is. */
    static boolean isBabble(VillagerEntityMCA v, String text) {
        return text != null && text.equals(LAST.get(v.getUUID()));
    }

    /** How a child talks, for any prompt that makes it speak. Empty for everyone else. */
    static String voice(VillagerEntityMCA v) {
        if (!enabled()) {
            return "";
        }
        return switch (v.getAgeState()) {
            case TODDLER -> "You are a toddler, about three years old: you talk in tiny sentences of two to five simple words, mix up and mispronounce words, "
                    + "use baby names for things, giggle, and get distracted easily. Nothing romantic or flirty, ever.";
            case CHILD -> "You are a child, about seven to ten years old: you talk like one, simply and excitedly, in short sentences with kid words and big "
                    + "feelings, and you do not really understand grown-up things like work, money, trade, war or romance. Nothing romantic or flirty, ever.";
            default -> "";
        };
    }

    /** What a child can and cannot do, for the chat prompt. */
    static String limits(VillagerEntityMCA v) {
        if (!child(v)) {
            return "";
        }
        return voice(v) + "\nYou cannot work, trade, sell, hire out, guard, fight, build or make deals: if asked, say so the way a child would (that is for "
                + "grown-ups, or you are too little). What you do is play: games like tag, hide and seek or follow the leader (follow them, or run about), "
                + "showing them things you found, asking lots of questions. You get peckish often and now and then ask grown-ups you like for a snack or "
                + "something sweet, and you eat when you are hungry.";
    }

    public static void forgetVillager(UUID id) {
        LAST.remove(id);
    }

    public static void reset() {
        LAST.clear();
    }

    private Ages() {
    }
}
