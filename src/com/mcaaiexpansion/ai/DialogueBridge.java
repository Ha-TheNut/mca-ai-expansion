package com.mcaaiexpansion.ai;

import com.mcaaiexpansion.Config;
import com.mcaaiexpansion.McaAiExpansion;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.resources.Dialogues;
import net.conczin.mca.resources.data.dialogue.Question;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Village options: the choices other addons add to MCA's Talk dialogue (MCA Capitals' petitions, pardons, fines,
 * foreign affairs...), offered to the AI so a player can simply ask for them in chat. The AI decides whether to go
 * ahead; the choice then runs through MCA's own dialogue code (Dialogues.selectAnswer), exactly as if the player had
 * clicked it, so every addon keeps its own rules, costs and results. What MCA would have shown on screen (the
 * villager's line, the next choices) is caught on its way to the client and handed to the AI instead.
 * No addon is needed: without any, there are simply no options.
 */
public final class DialogueBridge {
    /** MCA's own Talk choices: the AI has its own ways for these (chat, jokes, hugs, mca_action for customs). */
    private static final Set<String> MCA_OWN = Set.of("rock_paper_scissor", "hire", "stay", "apologize", "rumors", "chat", "joke", "story", "hug",
            "flirt", "kiss", "procreate", "procreate_engaged", "divorcePapers", "divorceInitiate", "adopt");
    private static final long STEP_MS = 120_000; // a follow-up question stays open this long
    private static final long CONFIRM_MIN_MS = 2_500; // a "yes" must come in a later message, not the same reply

    private record Step(String question, long until) {
    }

    private record Pending(String question, String answer, long at) {
    }

    private static final Map<String, Step> STEPS = new ConcurrentHashMap<>();
    private static final Map<String, Pending> CONFIRMS = new ConcurrentHashMap<>();

    /** What MCA sent to the player while an option ran (server thread only). */
    private static final class Capture {
        final ServerPlayer player;
        final List<Component> lines = new ArrayList<>();
        String next;
        List<String> nextAnswers;

        Capture(ServerPlayer player) {
            this.player = player;
        }
    }

    private static final ThreadLocal<Capture> CAPTURE = new ThreadLocal<>();

    private static String key(VillagerEntityMCA v, ServerPlayer p) {
        return v.getUUID() + "/" + p.getUUID();
    }

    public static boolean enabled() {
        return Config.get(Config.ADDON_OPTIONS::get, true);
    }

    private static String question(VillagerEntityMCA v, ServerPlayer p) {
        Step s = STEPS.get(key(v, p));
        if (s == null || System.currentTimeMillis() > s.until()) {
            STEPS.remove(key(v, p));
            return "main";
        }
        return s.question();
    }

    /** The options open right now: [id, label]. Server thread. */
    public static List<String[]> options(VillagerEntityMCA v, ServerPlayer p) {
        List<String[]> out = new ArrayList<>();
        if (!enabled() || p == null) {
            return out;
        }
        String q = question(v, p);
        try {
            Question question = Dialogues.getInstance().getQuestion(q);
            if (question == null) {
                return out;
            }
            for (String a : question.getValidAnswers(p, v)) {
                if (q.equals("main") && MCA_OWN.contains(a)) {
                    continue;
                }
                out.add(new String[]{a, label(q, a, p)});
            }
        } catch (Throwable t) {
            McaAiExpansion.warnOnce("bridge:options", "Could not read MCA's dialogue options", t);
        }
        return out;
    }

    private static String label(String question, String answer, ServerPlayer p) {
        String text = McaLines.text(Question.getTranslationKey(question, answer), p);
        if (text == null || text.isBlank()) {
            text = answer.replaceFirst("^[a-z]+_", "").replace('_', ' ');
        }
        return text.replaceAll("§.", "");
    }

    /** For the prompt: the open options, or "" if there are none. */
    public static String promptLine(VillagerEntityMCA v, ServerPlayer p) {
        List<String[]> opts = options(v, p);
        if (opts.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (String[] o : opts) {
            sb.append(sb.length() == 0 ? "" : "; ").append(o[0]).append(" = ").append(o[1]);
        }
        String q = question(v, p);
        String where = q.equals("main") ? "" : Prompts.t("addons.options_step", " (you are in the middle of this matter with them)");
        return Prompts.t("addons.options", "Village options you can act on for {player}{where}: {options}. Use village_option with the id, "
                        + "but only when they ask for that or clearly mean it, and only if you are willing; what happens is then up to the village, not you.",
                "player", p.getScoreboardName(), "where", where, "options", sb.toString());
    }

    /** Run an option for the player, as if they had clicked it. Server thread. */
    public static String choose(VillagerEntityMCA v, ServerPlayer p, String id, boolean confirmed) {
        if (!enabled()) {
            return "refused: village options are off on this server";
        }
        String answer = id == null ? "" : id.trim();
        String q = question(v, p);
        String[] match = null;
        for (String[] o : options(v, p)) {
            if (o[0].equalsIgnoreCase(answer) || o[1].equalsIgnoreCase(answer)) {
                match = o;
            }
        }
        if (match == null && !q.equals("main")) {
            STEPS.remove(key(v, p)); // they moved on: back to the start
            q = "main";
            for (String[] o : options(v, p)) {
                if (o[0].equalsIgnoreCase(answer) || o[1].equalsIgnoreCase(answer)) {
                    match = o;
                }
            }
        }
        if (match == null) {
            return "refused: that is not one of the options open right now";
        }
        answer = match[0];
        String k = key(v, p);
        long now = System.currentTimeMillis();
        List<? extends String> serious = Config.get(Config.ADDON_CONFIRM::get, List.of());
        if (serious.stream().anyMatch(answer::equalsIgnoreCase)) {
            Pending pend = CONFIRMS.get(k);
            boolean ok = confirmed && pend != null && pend.answer().equals(answer) && now - pend.at() >= CONFIRM_MIN_MS && now - pend.at() < STEP_MS;
            if (!ok) {
                CONFIRMS.put(k, new Pending(q, answer, now));
                return "not yet: \"" + match[1] + "\" is serious and cannot be undone. Ask " + p.getScoreboardName()
                        + " plainly whether they are sure; only when they answer yes in their next message, call village_option again with confirmed=true";
            }
            CONFIRMS.remove(k);
        }
        Capture cap = new Capture(p);
        CAPTURE.set(cap);
        try {
            Dialogues.getInstance().selectAnswer(v, p, q, answer);
        } catch (Throwable t) {
            McaAiExpansion.LOG.warn("Village option {} / {} failed", q, answer, t);
            return "refused: something went wrong";
        } finally {
            CAPTURE.remove();
        }
        McaAiExpansion.LOG.info("[options] {} chose \"{}\" ({}) with {}", p.getScoreboardName(), match[1], answer, v.getName().getString());
        StringBuilder r = new StringBuilder("done: \"").append(match[1]).append("\" went to the village");
        List<String> said = new ArrayList<>();
        for (Component c : cap.lines) {
            String w = McaLines.resolve(c, p);
            said.add((w == null ? c.getString() : w).replaceAll("§.", ""));
        }
        if (!said.isEmpty()) {
            r.append(". Its answer (say it in your own words, keep the meaning): ").append(String.join(" ", said));
        }
        STEPS.remove(k);
        if (cap.next != null && cap.nextAnswers != null && !cap.nextAnswers.isEmpty()) {
            STEPS.put(k, new Step(cap.next, now + STEP_MS));
            List<String> next = new ArrayList<>();
            for (String a : cap.nextAnswers) {
                next.add(a + " = " + label(cap.next, a, p));
            }
            r.append(". It now asks them to choose: ").append(String.join("; ", next))
                    .append(". Ask which they want (or pass on what they already said with village_option)");
        }
        return r.toString();
    }

    /**
     * Called for every packet MCA sends to a player: while an option runs for that player, MCA's dialogue screen
     * updates are kept for the AI instead of being sent. Returns true if the packet should not be sent.
     */
    public static boolean capture(Object payload, ServerPlayer player) {
        Capture cap = CAPTURE.get();
        if (cap == null || payload == null || player != cap.player) {
            return false;
        }
        String n = payload.getClass().getSimpleName();
        try {
            if (n.equals("InteractionDialogueQuestionResponse")) {
                Component c = field(payload, Component.class);
                if (c != null && !c.getString().isBlank()) {
                    cap.lines.add(c);
                }
                return true;
            }
            if (n.equals("InteractionDialogueResponse")) {
                cap.next = field(payload, String.class);
                @SuppressWarnings("unchecked")
                List<String> answers = field(payload, List.class);
                cap.nextAnswers = answers == null ? List.of() : List.copyOf(answers);
                return true;
            }
        } catch (Throwable t) {
            McaAiExpansion.warnOnce("bridge:capture", "Could not read MCA's dialogue packet " + n, t);
        }
        return false;
    }

    /** The first field of that type (MCA's packets are records on 1.21 and plain classes on 1.20). */
    @SuppressWarnings("unchecked")
    private static <T> T field(Object o, Class<T> type) throws IllegalAccessException {
        for (Field f : o.getClass().getDeclaredFields()) {
            if (!java.lang.reflect.Modifier.isStatic(f.getModifiers()) && type.isAssignableFrom(f.getType())) {
                f.setAccessible(true);
                Object val = f.get(o);
                if (val instanceof String s && type == Component.class) {
                    continue;
                }
                return (T) val;
            }
        }
        // 1.20: the line is kept as JSON text
        if (type == Component.class) {
            for (Field f : o.getClass().getDeclaredFields()) {
                if (!java.lang.reflect.Modifier.isStatic(f.getModifiers()) && f.getType() == String.class) {
                    f.setAccessible(true);
                    String json = (String) f.get(o);
                    return (T) com.mcaaiexpansion.McaNet.fromJson(json);
                }
            }
        }
        return null;
    }

    public static void forget(ServerPlayer p) {
        String id = "/" + p.getUUID();
        STEPS.keySet().removeIf(k -> k.endsWith(id));
        CONFIRMS.keySet().removeIf(k -> k.endsWith(id));
    }

    static String lower(String s) {
        return s.toLowerCase(Locale.ROOT);
    }

    private DialogueBridge() {
    }
}
