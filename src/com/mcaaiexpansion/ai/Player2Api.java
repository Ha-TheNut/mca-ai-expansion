package com.mcaaiexpansion.ai;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

/**
 * Player2's web API (https://api.player2.game/v1/openapi.json): logging in with a link (OAuth device flow) and what its
 * chat endpoint wants differently. No Minecraft classes here. A key is never logged.
 */
public final class Player2Api {
    public static final String WEB = "https://api.player2.game";
    public static final String APP = "http://127.0.0.1:4315";
    public static final String CHAT = WEB + "/v1/chat/completions";

    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    /** A login waiting for the player to approve it in the browser. */
    public record Device(String code, String userCode, String link, int interval, int expiresIn) {
        @Override
        public String toString() {
            return "Device[...]"; // the code is as good as a password until it is used
        }
    }

    /** Player2 said no. code: its short error name (authorization_pending, invalid_request...), or "http 500". */
    public static final class Refused extends IOException {
        public final String code;

        Refused(String code, String message) {
            super(message);
            this.code = code;
        }
    }

    /** Is this the online service (which needs a login)? */
    public static boolean online(String endpoint) {
        URI u = uri(endpoint);
        return u != null && "https".equalsIgnoreCase(u.getScheme()) && "api.player2.game".equalsIgnoreCase(u.getHost());
    }

    /** Is this the Player2 app on this computer (which needs none)? */
    static boolean app(String endpoint) {
        URI u = uri(endpoint);
        return u != null && u.getPort() == 4315;
    }

    private static URI uri(String s) {
        try {
            return s == null ? null : URI.create(s.trim());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** Player2's chat request: every message has a content, and online there is no model (Player2 picks it). */
    static JsonObject adapt(String endpoint, JsonObject body) {
        boolean online = online(endpoint);
        if (!online && !app(endpoint)) {
            return body;
        }
        JsonObject o = body.deepCopy();
        if (online) {
            o.remove("model");
        }
        if (o.get("messages") instanceof JsonArray messages) {
            for (JsonElement m : messages) {
                if (m.isJsonObject() && !m.getAsJsonObject().has("content")) {
                    m.getAsJsonObject().addProperty("content", "");
                }
            }
        }
        return o;
    }

    /** Start a login: the link for the player, and the code to ask about afterwards. */
    public static Device start(String base, String gameId) throws IOException, InterruptedException {
        JsonObject body = new JsonObject();
        body.addProperty("client_id", gameId);
        JsonObject r = send(base + "/v1/login/device/new", body, null, 15);
        String link = text(r, "verificationUriComplete");
        if (link.isEmpty()) {
            link = text(r, "verificationUri");
        }
        String code = text(r, "deviceCode");
        if (!link.startsWith("https://") || code.isEmpty()) {
            throw new IOException("Player2 sent no login link");
        }
        int interval = r.has("interval") ? r.get("interval").getAsInt() : 5;
        int expires = r.has("expiresIn") ? r.get("expiresIn").getAsInt() : 600;
        return new Device(code, text(r, "userCode"), link, Math.max(1, interval), Math.max(30, Math.min(3600, expires)));
    }

    /** Approved yet? The key, or null while the player has not answered. */
    public static String poll(String base, String gameId, Device d) throws IOException, InterruptedException {
        JsonObject body = new JsonObject();
        body.addProperty("client_id", gameId);
        body.addProperty("device_code", d.code());
        body.addProperty("grant_type", "urn:ietf:params:oauth:grant-type:device_code");
        try {
            return key(send(base + "/v1/login/device/token", body, null, 15));
        } catch (Refused e) {
            if (e.code.equals("authorization_pending") || e.code.equals("slow_down")) {
                return null;
            }
            throw e;
        }
    }

    /** The Player2 app on this computer, if it runs and is logged in, hands out a key without a link. Null if not. */
    public static String fromApp(String base, String gameId) throws InterruptedException {
        try {
            return key(send(base + "/v1/login/web/" + gameId, new JsonObject(), null, 5));
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /** The AI power (joules) left. */
    public static long power(String base, String gameId, String key) throws IOException, InterruptedException {
        JsonObject r = send(base + "/v1/joules", null, new String[]{key, gameId}, 15);
        if (!r.has("joules")) {
            throw new IOException("no balance in the answer");
        }
        return r.get("joules").getAsLong();
    }

    /** Something that can be a key: goes into a request header, so no spaces or line breaks. */
    public static boolean validKey(String key) {
        return key != null && key.length() <= 2048 && key.matches("[\\x21-\\x7e]+");
    }

    private static String key(JsonObject r) throws IOException {
        String key = text(r, "p2Key");
        if (!validKey(key)) {
            throw new IOException("Player2 sent no usable key");
        }
        return key;
    }

    private static String text(JsonObject o, String name) {
        return o.has(name) && o.get(name).isJsonPrimitive() ? o.get(name).getAsString() : "";
    }

    /** POST with a body, GET without. login: {key, game id} or null. */
    private static JsonObject send(String url, JsonObject body, String[] login, int seconds) throws IOException, InterruptedException {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(seconds))
                .header("Accept", "application/json");
        if (login != null) {
            b.header("Authorization", "Bearer " + login[0]).header("player2-game-key", login[1]);
        }
        if (body == null) {
            b.GET();
        } else {
            b.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8));
        }
        HttpResponse<String> r = HTTP.send(b.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        JsonObject o;
        try {
            o = JsonParser.parseString(r.body()).getAsJsonObject();
        } catch (RuntimeException e) {
            o = new JsonObject();
        }
        if (r.statusCode() / 100 != 2) {
            String code = text(o, "error"), more = text(o, "error_description");
            if (code.isEmpty()) {
                code = "http " + r.statusCode();
            }
            throw new Refused(code, more.isEmpty() ? code : more);
        }
        return o;
    }

    private Player2Api() {
    }
}
