package com.mcaaiexpansion.ai;

import com.mcaaiexpansion.V;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mcaaiexpansion.Config;
import com.mcaaiexpansion.McaAiExpansion;
import net.minecraft.server.MinecraftServer;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Every instruction the mod sends to the AI, by key, from text files that are easy to edit:
 * config/mca_ai_expansion/prompts/full/*.txt and .../condensed/*.txt, numbered in the order they appear in a prompt.
 * brain.promptStyle picks the set. A key missing from the condensed set uses the full text; a key missing everywhere
 * uses the wording built into the code, so a deleted file or line never breaks anything.
 * <p>
 * File format: "## key" on its own line starts an entry, the lines after it (until the next "## ") are its text, joined
 * with spaces into one paragraph unless a line is empty (a paragraph break). Lines starting with "#" (one # and a space)
 * are comments. {name} is filled in by the code (only the placeholders the full text shows).
 * <p>
 * The files are copied out of the mod jar on first start and never overwritten afterwards, so edits stay; delete a
 * file to get the mod's current one back. The full tool descriptions (04-tools.txt) are written from the tools
 * themselves, so they always match the code.
 */
public final class Prompts {
    /** In prompt order. */
    static final List<String> FILES = List.of("01-opening.txt", "02-self.txt", "03-rules.txt", "04-tools.txt", "05-group.txt",
            "06-promises-quests-dates.txt", "07-diary.txt", "08-memories.txt", "09-background.txt", "10-addons.txt");

    private static final Map<String, String> FULL = new ConcurrentHashMap<>();
    private static final Map<String, String> CONDENSED = new ConcurrentHashMap<>();
    private static volatile boolean loaded;

    /** The text for key in the chosen style, else the built-in wording; {name} placeholders filled from pairs. */
    public static String t(String key, String builtIn, Object... pairs) {
        String s = null;
        if (condensed()) {
            s = CONDENSED.get(key);
        }
        if (s == null) {
            s = FULL.get(key);
        }
        if (s == null) {
            s = builtIn;
        } else {
            // file entries cannot keep leading or trailing spaces and line breaks; the code relies on the built-in ones
            int a = 0, b = builtIn.length();
            while (a < b && Character.isWhitespace(builtIn.charAt(a))) {
                a++;
            }
            while (b > a && Character.isWhitespace(builtIn.charAt(b - 1))) {
                b--;
            }
            s = builtIn.substring(0, a) + s.strip() + builtIn.substring(b);
        }
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            s = s.replace("{" + pairs[i] + "}", String.valueOf(pairs[i + 1]));
        }
        return s;
    }

    public static boolean condensed() {
        return "condensed".equalsIgnoreCase(Config.get(Config.BRAIN_PROMPT_STYLE::get, "full"));
    }

    /** A tool's description as sent to the AI. */
    static String tool(String name, String builtIn) {
        return t("tool." + name, builtIn);
    }

    /** A tool's argument schema as sent to the AI, with each argument's description from the files. */
    static JsonObject params(String tool, JsonObject builtIn) {
        return paramsAt("tool." + tool, builtIn);
    }

    /** As params, for keys under prefix ("tool.group_act" -> "tool.group_act.villagers"). */
    static JsonObject paramsAt(String prefix, JsonObject builtIn) {
        if (!loaded || builtIn == null || !builtIn.has("properties")) {
            return builtIn;
        }
        JsonObject copy = builtIn.deepCopy();
        JsonObject props = copy.getAsJsonObject("properties");
        for (Map.Entry<String, JsonElement> e : props.entrySet()) {
            if (e.getValue().isJsonObject()) {
                JsonObject p = e.getValue().getAsJsonObject();
                String d = p.has("description") ? p.get("description").getAsString() : "";
                String s = t(prefix + "." + e.getKey(), d);
                if (s.isEmpty()) {
                    p.remove("description");
                } else {
                    p.addProperty("description", s);
                }
            }
        }
        return copy;
    }

    // ---- files ----

    private static Path dir(MinecraftServer server, String style) {
        return V.serverDir(server).resolve("config").resolve("mca_ai_expansion").resolve("prompts").resolve(style);
    }

    /** Server start: copy the mod's files out if missing, then read both sets. */
    public static void load(MinecraftServer server) {
        FULL.clear();
        CONDENSED.clear();
        try {
            for (String style : new String[]{"full", "condensed"}) {
                Path d = dir(server, style);
                Files.createDirectories(d);
                for (String f : FILES) {
                    Path file = d.resolve(f);
                    String text = style.equals("full") && f.equals("04-tools.txt") ? toolsFile() : resource(style, f);
                    if (text == null) {
                        continue;
                    }
                    String stamped = STAMP + Integer.toHexString(text.hashCode()) + "\n" + text;
                    if (!Files.exists(file)) {
                        Files.writeString(file, stamped, StandardCharsets.UTF_8);
                    } else if (untouched(Files.readString(file, StandardCharsets.UTF_8)) && !Files.readString(file, StandardCharsets.UTF_8).equals(stamped)) {
                        Files.writeString(file, stamped, StandardCharsets.UTF_8); // the mod's own copy, never edited: the current wording
                        McaAiExpansion.LOG.info("[prompts] {}/{} updated to this version's wording", style, f);
                    }
                }
                Map<String, String> into = style.equals("full") ? FULL : CONDENSED;
                for (String f : FILES) {
                    Path file = d.resolve(f);
                    if (Files.exists(file)) {
                        into.putAll(parse(Files.readString(file, StandardCharsets.UTF_8)));
                    }
                }
            }
            Path readme = dir(server, "").resolve("README.txt");
            if (!Files.exists(readme)) {
                String r = resource("", "README.txt");
                if (r != null) {
                    Files.writeString(readme, r, StandardCharsets.UTF_8);
                }
            }
            loaded = true;
            McaAiExpansion.LOG.info("[prompts] {} full and {} condensed texts loaded; using {}", FULL.size(), CONDENSED.size(), condensed() ? "condensed" : "full");
        } catch (Exception e) {
            McaAiExpansion.LOG.warn("Could not read the prompt files; using the built-in wording", e);
        }
    }

    public static void reset() {
        FULL.clear();
        CONDENSED.clear();
        loaded = false;
    }

    /** First line of a file the mod wrote: the hash of what follows, so an unedited copy can be refreshed on update. */
    private static final String STAMP = "# written by MCA AI Expansion (edit freely: an edited file is never replaced) ";

    /** The file is the mod's own copy, unedited since it was written (or from before stamps, never: kept). */
    private static boolean untouched(String content) {
        String c = content.replace("\r\n", "\n");
        if (!c.startsWith(STAMP)) {
            return false;
        }
        int nl = c.indexOf('\n');
        if (nl < 0) {
            return false;
        }
        String hash = c.substring(STAMP.length(), nl).trim();
        return hash.equals(Integer.toHexString(c.substring(nl + 1).hashCode()));
    }

    private static String resource(String style, String file) {
        String path = "/prompts/" + (style.isEmpty() ? "" : style + "/") + file;
        try (InputStream in = Prompts.class.getResourceAsStream(path)) {
            return in == null ? null : new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return null;
        }
    }

    static Map<String, String> parse(String text) {
        Map<String, String> out = new LinkedHashMap<>();
        String key = null;
        List<String> paras = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        for (String raw : text.replace("\r", "").split("\n", -1)) {
            String line = raw.strip();
            if (line.startsWith("## ")) {
                if (key != null) {
                    out.put(key, join(paras, cur));
                }
                key = line.substring(3).trim();
                paras = new ArrayList<>();
                cur = new StringBuilder();
            } else if (line.startsWith("# ") || line.equals("#")) {
                // comment
            } else if (key != null) {
                if (line.isEmpty()) {
                    if (cur.length() > 0) {
                        paras.add(cur.toString());
                        cur = new StringBuilder();
                    }
                } else {
                    if (cur.length() > 0) {
                        cur.append(line.startsWith("- ") ? "\n" : " ");
                    }
                    cur.append(line);
                }
            }
        }
        if (key != null) {
            out.put(key, join(paras, cur));
        }
        return out;
    }

    private static String join(List<String> paras, StringBuilder cur) {
        List<String> all = new ArrayList<>(paras);
        if (cur.length() > 0) {
            all.add(cur.toString());
        }
        return String.join("\n", all);
    }

    /** 04-tools.txt, full: written from the tools themselves (their built-in wording). */
    private static String toolsFile() {
        StringBuilder sb = new StringBuilder();
        sb.append("# Tool descriptions the AI sees, full wording. \"## tool.NAME\" is what the tool does; \"## tool.NAME.ARG\" describes one of its arguments.\n");
        sb.append("# Written from the mod's own tools on first start; delete this file to get the current ones back.\n\n");
        for (Tool t : Tools.all()) {
            sb.append("## tool.").append(t.name()).append('\n').append(wrap(t.builtInDescription())).append("\n\n");
            JsonObject p = t.builtInParameters();
            if (p != null && p.has("properties")) {
                for (Map.Entry<String, JsonElement> e : p.getAsJsonObject("properties").entrySet()) {
                    JsonObject o = e.getValue().getAsJsonObject();
                    if (o.has("description")) {
                        sb.append("## tool.").append(t.name()).append('.').append(e.getKey()).append('\n')
                                .append(wrap(o.get("description").getAsString())).append("\n\n");
                    }
                }
            }
        }
        sb.append("# ---- talking to a whole group at once (GroupBrain) ----\n\n");
        for (JsonElement el : GroupBrain.tools(true)) {
            JsonObject f = el.getAsJsonObject().getAsJsonObject("function");
            String n = f.get("name").getAsString();
            String key = "tool." + (n.equals("look_around") ? "group_look_around" : n);
            sb.append("## ").append(key).append('\n').append(wrap(f.get("description").getAsString())).append("\n\n");
            JsonObject p = f.getAsJsonObject("parameters");
            if (p != null && p.has("properties")) {
                for (Map.Entry<String, JsonElement> e : p.getAsJsonObject("properties").entrySet()) {
                    JsonObject o = e.getValue().getAsJsonObject();
                    if (o.has("description")) {
                        sb.append("## ").append(key).append('.').append(e.getKey()).append('\n').append(wrap(o.get("description").getAsString())).append("\n\n");
                    }
                }
            }
        }
        return sb.toString();
    }

    /** Long text over several lines (for editing); parse() joins them back with spaces. */
    static String wrap(String s) {
        StringBuilder out = new StringBuilder();
        for (String para : s.split("\n")) {
            if (out.length() > 0) {
                out.append(para.startsWith("- ") ? "\n" : "\n\n");
            }
            int col = 0;
            for (String w : para.split(" ")) {
                if (col > 0 && col + w.length() > 110 && !w.equals("-")) {
                    out.append('\n');
                    col = 0;
                } else if (col > 0) {
                    out.append(' ');
                    col++;
                }
                out.append(w);
                col += w.length();
            }
        }
        return out.toString();
    }

    private Prompts() {
    }
}
