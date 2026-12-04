package com.mcaaiexpansion.client;

import com.mcaaiexpansion.net.TalkPayloads;
import net.minecraft.client.Minecraft;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Client only: the conversation shown in MCA's menu while talking to a villager (see InteractScreenTalkMixin). */
public final class ClientTalk {
    private static UUID villager;
    private static List<String> lines = new ArrayList<>();
    private static boolean thinking;
    /** set when the server answered "no menu talk here": the screen then falls back to MCA's own dialogue */
    private static UUID refused;

    public static void open(UUID id) {
        villager = id;
        lines = new ArrayList<>();
        thinking = true; // until the history arrives
        refused = null;
        com.mcaaiexpansion.Platform.sendToServer(new TalkPayloads.Open(id));
    }

    public static void say(String text) {
        if (villager == null || thinking || text.isBlank()) {
            return;
        }
        String t = text.length() > TalkPayloads.MAX_TEXT ? text.substring(0, TalkPayloads.MAX_TEXT) : text;
        lines.add("y|" + t);
        thinking = true;
        com.mcaaiexpansion.Platform.sendToServer(new TalkPayloads.Say(villager, t));
    }

    public static void accept(TalkPayloads.History h) {
        com.mcaaiexpansion.McaAiExpansion.LOG.info("[talk-ui] history: enabled={} thinking={} lines={} last={}", h.enabled(), h.thinking(), h.lines().size(),
                h.lines().isEmpty() ? "" : h.lines().get(h.lines().size() - 1));
        if (!h.villager().equals(villager)) {
            return;
        }
        if (!h.enabled()) {
            refused = h.villager();
            return;
        }
        lines = new ArrayList<>(h.lines());
        thinking = h.thinking();
        serial++;
    }

    private static int serial;

    /** Goes up by one with every conversation update from the server (for screens that show new lines as they come). */
    public static int serial() {
        return serial;
    }

    /** A line that happened on the client side (MCA's own words for a custom), shown until the next history arrives. */
    public static void addLocal(String line) {
        if (villager != null) {
            lines.add(line);
        }
    }

    public static void close() {
        villager = null;
        lines = new ArrayList<>();
        thinking = false;
    }

    public static List<String> lines() {
        List<String> out = new ArrayList<>();
        for (String l : lines) {
            if (!l.startsWith("p|")) {
                out.add(l);
            }
        }
        return out;
    }

    /** The lines as plain text (Townstead's emotion tags left out), for showing them anywhere but Townstead's frame. */
    public static List<String> plainLines() {
        List<String> out = new ArrayList<>();
        for (String l : lines()) {
            out.add(com.mcaaiexpansion.ai.Emotes.strip(l));
        }
        return out;
    }

    /** The villager's open offer {id, kind, a, b, c}, or null. */
    public static String[] offer() {
        for (String l : lines) {
            if (l.startsWith("p|")) {
                String[] p = l.split("\\|", 6);
                if (p.length >= 5) {
                    return new String[]{p[1], p[2], p[3], p[4], p.length > 5 ? p[5] : ""};
                }
            }
        }
        return null;
    }

    /** The player clicked [Pay]: the server takes it from their inventory (the same command as the chat link). */
    public static void pay(String id) {
        var mc = Minecraft.getInstance();
        if (mc.player != null && mc.player.connection != null) {
            mc.player.connection.sendCommand("mcaai pay " + id);
            lines.removeIf(l -> l.startsWith("p|"));
        }
    }

    public static boolean thinking() {
        return thinking;
    }

    /** Did the server turn menu talk down for this villager? (asked once: the answer is cleared) */
    public static boolean takeRefused(UUID id) {
        if (id.equals(refused)) {
            refused = null;
            return true;
        }
        return false;
    }

    public static boolean active() {
        return villager != null && Minecraft.getInstance().player != null;
    }

    private ClientTalk() {
    }
}
