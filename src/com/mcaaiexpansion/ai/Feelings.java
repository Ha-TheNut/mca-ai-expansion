package com.mcaaiexpansion.ai;

import com.mcaaiexpansion.Config;
import com.mcaaiexpansion.McaAiExpansion;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.ai.Memories;
import net.conczin.mca.resources.Dialogues;
import net.conczin.mca.resources.data.dialogue.Question;
import net.minecraft.server.level.ServerPlayer;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Hearts from conversation, decided by the villager's AI from everything it knows (personality, traits, mood, health,
 * job, family, current hearts, what was said). Gains never tire a villager out: heart particles and a better mood, with
 * a daily cap per player so talk cannot be farmed. Losses go through MCA's own call (angry particles, sensitive
 * villagers hurt twice as much). Patience is MCA's interaction fatigue, one meter: requests the villager acts on and
 * lost hearts wear it down, plain talk never does, and it recovers on MCA's timer; the AI sees it and may take hearts
 * off a player who pesters. Also MCA's own customs (hire, stay, child, adopt, divorce, rumours, rock paper
 * scissors) started by the AI.
 */
public final class Feelings {
    private record Day(long day, int gained) {
    }

    private static final Map<String, Day> GAINED = new ConcurrentHashMap<>();
    private static final Map<String, Long> LAST = new ConcurrentHashMap<>();

    /** In the tool set of a real conversation: the reply carries its own feeling mark, so a heart change costs no extra AI request. */
    public static final String MARK_KEY = "#feel_mark";
    /** Sent with the player's message only, never stored in the chat memory. */
    public static final String REMINDER = "\n(Private reminder: end your reply with [[feel N kind]].)";
    private static final java.util.regex.Pattern MARK = java.util.regex.Pattern.compile("\\[\\[\\s*(?:feel\\s*)?([+-]?\\d{1,2})\\s*([A-Za-z_]*)[^\\]]*\\]\\]",
            java.util.regex.Pattern.CASE_INSENSITIVE);
    private static final java.util.regex.Pattern ANY_MARK = java.util.regex.Pattern.compile("\\s*\\[\\[[^\\]]*(?:\\]\\]|$)");

    public static boolean hasMark(String text) {
        return text != null && MARK.matcher(text).find();
    }

    /** The reply without its mark (also one cut off at the end). */
    public static String stripMark(String text) {
        return text == null ? "" : ANY_MARK.matcher(text).replaceAll("").trim();
    }

    /** Applies the last feeling mark in the reply, with what this villager's personality makes of that kind of moment (server thread). */
    public static void fromReply(VillagerEntityMCA v, ServerPlayer p, String text) {
        if (!v.isAlive() || p.hasDisconnected()) {
            return;
        }
        java.util.regex.Matcher m = MARK.matcher(text);
        String number = null, kind = "";
        while (m.find()) {
            number = m.group(1);
            kind = m.group(2).toLowerCase(java.util.Locale.ROOT);
        }
        if (number == null) {
            return;
        }
        int step = Config.get(Config.CHAT_HEARTS_MAX_STEP::get, 5);
        int amount = Math.max(-step, Math.min(step, Integer.parseInt(number.replace("+", ""))));
        if (amount > 0) {
            amount += Personalities.talkBonus(v, p, kind, amount) + Quirks.loveBonus(v, kind);
            amount = Math.min(amount, Config.get(Config.CHAT_HEARTS_TALK_MAX::get, 5)); // nice words alone only go so far
        }
        if (amount != 0) {
            change(v, p, amount, kind.isEmpty() ? "how the talk felt" : kind);
        }
        Dates.felt(v, p, amount, kind); // a date is judged by how the talk lands
        Loyalty.talk(v, p, amount, kind);
        if (amount > 0) {
            Secrets.warmed(v, p, kind); // returned flirting can become something unspoken
        }
    }

    /**
     * Requests the villager acted on wear down its patience: MCA's own interaction fatigue (saved with the villager,
     * one point back every interactionFatigueCooldown ticks, 4 minutes by default). Plain talk and gained hearts never do.
     */
    public static void asked(VillagerEntityMCA v, ServerPlayer p, int requests) {
        if (onBusiness(v, p)) {
            return; // working for them (paid work, their build): sorting out the details is part of the job, not pestering
        }
        requests = Personalities.fatigue(v, requests); // introverts tire faster, extroverts slower
        if (requests > 0) {
            v.getVillagerBrain().getMemoriesForPlayer(p).modInteractionFatigue(requests);
        }
    }

    /** Tools for planning and running a build or paid work: never wear down patience (rotating a plan is not a favour). */
    private static final java.util.Set<String> BUSINESS = java.util.Set.of(
            "plan_build", "dig_out_space", "skip_natural_blocks", "swap_build_block", "adjust_build", "show_build_outline", "confirm_build", "set_material_chest", "set_build_clearing", "build_status",
            "pause_build", "resume_build", "join_build", "leave_build", "cancel_build", "offer_work", "adjust_work_area", "set_work_chest",
            "show_work_area", "save_work_area", "list_work_areas", "start_work", "check_storage", "ask_payment", "offer_trade");

    static boolean businessTool(String action) {
        String name = action.contains(" ") ? action.substring(0, action.indexOf(' ')) : action;
        return BUSINESS.contains(name);
    }

    /** Doing paid work for this player, or on (or planning) a build of theirs. */
    static boolean onBusiness(VillagerEntityMCA v, ServerPlayer p) {
        Contracts.Contract k = Contracts.of(v, p);
        if (k != null && k.working) {
            return true;
        }
        return com.mcaaiexpansion.build.Builds.jobOf(v).map(j -> p.getUUID().toString().equals(j.owner)).orElse(false);
    }

    /** For the prompt: patience wearing thin / nearly gone (from MCA's interaction fatigue), or "". */
    public static String patience(VillagerEntityMCA v, ServerPlayer p) {
        int f = v.getVillagerBrain().getMemoriesForPlayer(p).getInteractionFatigue();
        if (f < 4 || onBusiness(v, p)) {
            return "";
        }
        return "Your patience with " + p.getScoreboardName() + (f < 8 ? " is wearing thin: they have been asking a lot of you lately."
                : " is nearly gone: they keep on at you with request after request.");
    }

    /**
     * The daily warmth budget, shared by conversation and gifts: how many of the wanted hearts may still be gained today
     * from this villager (and books them). Losses never use it.
     */
    public static int budget(VillagerEntityMCA v, ServerPlayer p, int want) {
        if (want <= 0) {
            return want;
        }
        String key = v.getUUID() + "/" + p.getUUID();
        long day = v.level().getDayTime() / 24000L;
        Day d = GAINED.get(key);
        int gained = d == null || d.day() != day ? 0 : d.gained();
        int allowed = Math.max(0, Math.min(want, Config.get(Config.CHAT_HEARTS_DAILY_GAIN::get, 20) - gained));
        if (allowed > 0) {
            GAINED.put(key, new Day(day, gained + allowed));
        }
        return allowed;
    }

    private static int gainedToday(VillagerEntityMCA v, ServerPlayer p) {
        Day d = GAINED.get(v.getUUID() + "/" + p.getUUID());
        return d == null || d.day() != v.level().getDayTime() / 24000L ? 0 : d.gained();
    }

    /** Hearts that do not wait for the daily limit (a finished task) still count toward it, so talk and gifts stop sooner. */
    public static void book(VillagerEntityMCA v, ServerPlayer p, int hearts) {
        if (hearts <= 0) {
            return;
        }
        String key = v.getUUID() + "/" + p.getUUID();
        long day = v.level().getDayTime() / 24000L;
        GAINED.put(key, new Day(day, gainedToday(v, p) + hearts));
    }

    /** For the prompt: how much they already won you over today. Near the limit it softly has to get on with its day. */
    public static String warmedToday(VillagerEntityMCA v, ServerPlayer p) {
        int cap = Config.get(Config.CHAT_HEARTS_DAILY_GAIN::get, 20), got = gainedToday(v, p);
        if (cap <= 0 || got * 10 < cap * 6) {
            return "";
        }
        if (got >= cap) {
            return "You have had a lovely time with " + p.getScoreboardName() + " today and you like them, but you really need to get on with your day now: "
                    + "say so warmly, in your own way, and end the conversation soon (end_conversation). It is not about them; you just have things to do.";
        }
        return "You are enjoying " + p.getScoreboardName() + "'s company, but you have things to do today: you may softly start to wrap up (you will need to get going soon).";
    }

    public static String change(VillagerEntityMCA v, ServerPlayer p, int amount, String reason) {
        if (!Config.get(Config.CHAT_HEARTS_FROM_TALK::get, true)) {
            return "noted (feelings from talk are off on this server)";
        }
        int step = Config.get(Config.CHAT_HEARTS_MAX_STEP::get, 5);
        amount = Math.max(-step, Math.min(step, amount));
        if (amount == 0) {
            return "nothing changed";
        }
        String key = v.getUUID() + "/" + p.getUUID();
        long now = v.level().getGameTime();
        Long last = LAST.get(key);
        if (last != null && now - last < 100) {
            return "refused: your feelings already moved just now";
        }
        Memories m = v.getVillagerBrain().getMemoriesForPlayer(p);
        int before = m.getHearts();
        if (amount > 0) {
            amount = Personalities.talkGain(v, amount); // friendly warm faster, crabby slower
            if (amount <= 0) {
                return "you are not easily won over; it did not move you much";
            }
            if (gainedToday(v, p) * 2 >= Config.get(Config.CHAT_HEARTS_DAILY_GAIN::get, 20)) {
                amount = Math.min(amount, 1); // past half the day's warmth: it still likes them, but slowly
            }
            amount = budget(v, p, amount);
            if (amount <= 0) {
                return "refused: you already warmed to them a lot today";
            }
        }
        LAST.put(key, now);
        if (amount > 0) {
            // a good conversation never wears them out: hearts, heart particles and mood, without MCA's interaction fatigue
            m.modHearts(amount);
            v.level().broadcastEntityEvent(v, (byte) 16);
            v.getVillagerBrain().modifyMoodValue(amount);
        } else {
            v.getVillagerBrain().rewardHearts(p, amount); // MCA's own: angry particles, fatigue, mood (sensitive: losses x2)
        }
        int after = v.getVillagerBrain().getMemoriesForPlayer(p).getHearts();
        McaAiExpansion.LOG.info("[hearts] {} -> {}: {}{} ({} -> {}){}", v.getName().getString(), p.getScoreboardName(), amount > 0 ? "+" : "", amount,
                before, after, reason == null || reason.isBlank() ? "" : ": " + reason);
        return "you feel " + (amount > 0 ? "warmer" : "cooler") + " toward " + p.getScoreboardName() + " (" + Relations.heartsWords(after) + ")";
    }

    private static final Set<String> ACTIONS = Set.of("hire", "stay", "procreate", "procreate_engaged", "adopt", "divorceInitiate", "divorcePapers",
            "rock_paper_scissor");

    /** Start one of MCA's own dialogue answers from its main menu, exactly as if the player had picked it there. */
    public static String mcaAction(VillagerEntityMCA v, ServerPlayer p, String action) {
        String a = action == null ? "" : action.trim();
        String match = null;
        for (String s : ACTIONS) {
            if (s.equalsIgnoreCase(a)) {
                match = s;
            }
        }
        if (match == null) {
            return "refused: not one of the customs (" + String.join(", ", ACTIONS) + ")";
        }
        if (!MenuTalk.talking(p, v)) {
            return "refused: that needs " + p.getScoreboardName() + " to talk with you face to face";
        }
        if (match.equals("hire") && !Tools.job(v).contains("adventurer")) {
            return "refused: that custom is only for wandering adventurers who become mercenaries; to be paid for a job (chopping, farming, fishing...) "
                    + "agree a price and offer it with offer_work";
        }
        try {
            Question main = Dialogues.getInstance().getQuestion("main");
            List<String> valid = main == null ? List.of() : main.getValidAnswers(p, v);
            if (!valid.contains(match)) {
                return "refused: that is not possible between you right now (for example you would need to be married, engaged, or closer)";
            }
            Dialogues.getInstance().selectAnswer(v, p, "main", match);
            return "started: the custom now plays out in front of them (they may be asked to confirm); say a few words at most";
        } catch (Throwable t) {
            McaAiExpansion.LOG.warn("MCA action {} failed", match, t);
            return "refused: something went wrong";
        }
    }

    public static void reset() {
        GAINED.clear();
        LAST.clear();
    }

    private Feelings() {
    }
}
