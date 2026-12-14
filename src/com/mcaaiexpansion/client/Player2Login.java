package com.mcaaiexpansion.client;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mcaaiexpansion.McaAiExpansion;
import com.mcaaiexpansion.Platform;
import com.mcaaiexpansion.net.Player2Payloads;
import net.minecraft.client.Minecraft;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

/**
 * The player's own Player2 logins, kept on their computer, one per server address (and one for all single player
 * worlds). A server is only ever sent the login that was made on it. Not in the config folder: that gets shared in modpacks.
 */
public final class Player2Login {
    public static void accept(Player2Payloads.ToClient p) {
        String where = where();
        switch (p.what()) {
            case Player2Payloads.KEEP -> change(where, p.key());
            case Player2Payloads.FORGET -> change(where, null);
            case Player2Payloads.ASK -> {
                JsonObject all = read();
                Platform.sendToServer(new Player2Payloads.Answer(where != null && all.has(where) ? all.get(where).getAsString() : ""));
            }
            default -> {
            }
        }
    }

    /** Where we play, or null when there is no telling (then nothing is kept). */
    private static String where() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.hasSingleplayerServer()) {
            return "singleplayer";
        }
        return mc.getCurrentServer() == null ? null : "server " + mc.getCurrentServer().ip.trim().toLowerCase(Locale.ROOT);
    }

    private static Path file() {
        return Minecraft.getInstance().gameDirectory.toPath().resolve("mca_ai_expansion_login").resolve("player2.json");
    }

    private static JsonObject read() {
        try {
            return Files.exists(file()) ? JsonParser.parseString(Files.readString(file(), StandardCharsets.UTF_8)).getAsJsonObject() : new JsonObject();
        } catch (Exception e) {
            McaAiExpansion.LOG.warn("Could not read the saved Player2 login: {}", e.getClass().getSimpleName()); // not its text: it may quote the key
            return new JsonObject();
        }
    }

    private static void change(String where, String key) {
        if (where == null) {
            return;
        }
        JsonObject all = read();
        if (key == null) {
            if (all.remove(where) == null) {
                return;
            }
        } else {
            all.addProperty(where, key);
        }
        com.mcaaiexpansion.Persist.write(file(), all.toString());
    }

    private Player2Login() {
    }
}
