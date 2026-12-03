package com.mcaaiexpansion.ai;

import com.mcaaiexpansion.McaAiExpansion;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The AI writes its private marks in many small variations of the format it was given ("[[promise own | now | ...]]",
 * "minutes:5", the words left out...). A strict reader threw those away without a trace, so promises and plans never
 * happened. These turn the common variations into the exact form the readers expect, and log what still cannot be read.
 */
final class MarkFix {
    private static final Pattern PROMISE = Pattern.compile("\\[\\[\\s*promise\\b([^\\]]*)(?:\\]\\]|$)", Pattern.CASE_INSENSITIVE);
    private static final Pattern PLAN = Pattern.compile("\\[\\[\\s*do\\b([^\\]]*)(?:\\]\\]|$)", Pattern.CASE_INSENSITIVE);
    private static final Pattern ANY = Pattern.compile("\\[\\[\\s*([a-zA-Z]+)[^\\]]*(?:\\]\\]|$)");
    private static final Set<String> PLAN_KINDS = Set.of("eat", "home", "wait", "stroll");

    /** Promise marks in the exact form: [[promise KIND WHEN [ARG] | PLAN | WORDS]]. */
    static String promise(String text) {
        if (text == null || !text.toLowerCase(Locale.ROOT).contains("[[promise")) {
            return text;
        }
        Matcher m = PROMISE.matcher(text);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            String fixed = promiseMark(m.group(1));
            m.appendReplacement(out, Matcher.quoteReplacement(fixed == null ? m.group(0) : fixed));
        }
        m.appendTail(out);
        return out.toString();
    }

    private static String promiseMark(String inner) {
        List<String> parts = parts(inner);
        if (parts.isEmpty()) {
            return null;
        }
        String first = parts.remove(0);
        List<String> words = new ArrayList<>(List.of(first.split("\\s+")));
        String kind = "own";
        if (!words.isEmpty() && (words.get(0).equalsIgnoreCase("own") || words.get(0).equalsIgnoreCase("asked"))) {
            kind = words.remove(0).toLowerCase(Locale.ROOT);
        }
        if (words.isEmpty() || words.get(0).isBlank()) {
            if (parts.isEmpty()) {
                return null;
            }
            words = new ArrayList<>(List.of(parts.remove(0).split("\\s+")));
        }
        while (!words.isEmpty() && (words.get(0).equalsIgnoreCase("own") || words.get(0).equalsIgnoreCase("asked") || words.get(0).equalsIgnoreCase("kind"))) {
            words.remove(0); // "asked|own WHEN": the template copied as it was written
        }
        if (words.isEmpty()) {
            if (parts.isEmpty()) {
                return null;
            }
            words = new ArrayList<>(List.of(parts.remove(0).split("\\s+")));
        }
        String head = words.remove(0).toLowerCase(Locale.ROOT);
        if (head.equals("when")) {
            head = "now"; // the WHEN placeholder left in: it happens now (a wait in the plan still waits)
        }
        String when = head, arg = "";
        int colon = head.indexOf(':');
        if (colon > 0) { // "minutes:5", "person:Marie"
            when = head.substring(0, colon);
            arg = head.substring(colon + 1);
        }
        if (!Promises.WHEN.contains(when)) {
            return null;
        }
        String rest = String.join(" ", words).trim();
        String plan;
        if (!rest.isEmpty() && (rest.contains(";") || startsWithVerb(rest))) {
            plan = rest; // the plan came straight after WHEN, without a "|"
        } else {
            arg = (arg + " " + rest).trim();
            if (parts.isEmpty()) {
                return null;
            }
            plan = parts.remove(0);
        }
        String said = parts.isEmpty() ? "I'm back." : String.join(" ", parts);
        return "[[promise " + kind + " " + when + (arg.isEmpty() ? "" : " " + arg) + " | " + plan + " | " + said + "]]";
    }

    private static boolean startsWithVerb(String s) {
        String w = s.split("[\\s:;]", 2)[0].toLowerCase(Locale.ROOT);
        return Promises.VERBS.contains(w) && s.length() > w.length() && (s.charAt(w.length()) == ':' || s.charAt(w.length()) == ';');
    }

    /** Plan marks in the exact form: [[do KIND MINUTES | status | words]]. */
    static String plan(String text) {
        if (text == null || !text.toLowerCase(Locale.ROOT).contains("[[do")) {
            return text;
        }
        Matcher m = PLAN.matcher(text);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            String fixed = planMark(m.group(1));
            m.appendReplacement(out, Matcher.quoteReplacement(fixed == null ? m.group(0) : fixed));
        }
        m.appendTail(out);
        return out.toString();
    }

    private static String planMark(String inner) {
        List<String> parts = parts(inner);
        if (parts.isEmpty()) {
            return null;
        }
        List<String> head = new ArrayList<>(List.of(parts.remove(0).replace(':', ' ').split("\\s+")));
        if (head.isEmpty() || !PLAN_KINDS.contains(head.get(0).toLowerCase(Locale.ROOT))) {
            return null;
        }
        String kind = head.remove(0).toLowerCase(Locale.ROOT);
        String minutes = null;
        if (!head.isEmpty() && head.get(0).matches("\\d{1,2}")) {
            minutes = head.remove(0);
        } else if (!parts.isEmpty() && parts.get(0).replaceAll("\\D", "").matches("\\d{1,2}") && parts.get(0).length() <= 12) {
            minutes = parts.remove(0).replaceAll("\\D", "");
        }
        if (minutes == null) {
            minutes = "3";
        }
        String status = !head.isEmpty() ? String.join(" ", head) : parts.isEmpty() ? kind : parts.remove(0);
        if (status.length() > 60) {
            status = status.substring(0, 60);
        }
        String said = parts.isEmpty() ? "" : String.join(" ", parts);
        return "[[do " + kind + " " + Math.max(1, Math.min(5, Integer.parseInt(minutes))) + " | " + status + " | " + said + "]]";
    }

    private static List<String> parts(String inner) {
        List<String> out = new ArrayList<>();
        for (String p : inner.replaceFirst("^[\\s:|,-]+", "").split("\\|")) {
            String t = p.trim();
            if (!t.isEmpty()) {
                out.add(t);
            }
        }
        return out;
    }

    /** A reply's marks that none of the readers could use: logged, so a format drift shows up. */
    static void audit(String villager, String raw) {
        if (raw == null || !raw.contains("[[")) {
            return;
        }
        Matcher m = ANY.matcher(raw);
        while (m.find()) {
            String kind = m.group(1).toLowerCase(Locale.ROOT);
            String mark = m.group(0);
            boolean ok = switch (kind) {
                case "promise" -> Promises.hasMark(mark);
                case "do" -> Plans.hasPlan(mark);
                case "feel" -> Feelings.hasMark(mark);
                case "date" -> Dates.hasMark(mark);
                default -> true;
            };
            if (!ok) {
                McaAiExpansion.LOG.info("[marks] {} wrote a {} mark that could not be read: {}", villager, kind, mark.length() > 300 ? mark.substring(0, 300) : mark);
            }
        }
    }

    private MarkFix() {
    }
}
