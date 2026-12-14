package com.mcaaiexpansion.ai;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

/** Minimal OpenAI-compatible /chat/completions client (works with Anthropic's OpenAI-compatible endpoint too). */
public final class LlmClient {
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build();

    public static final class LlmException extends Exception {
        public final int status;

        LlmException(int status, String message) {
            super(message);
            this.status = status;
        }
    }

    public static JsonObject post(String endpoint, String token, JsonObject body, int timeoutSeconds) throws LlmException {
        body = Player2Api.adapt(endpoint, body);
        try {
            HttpRequest.Builder req = HttpRequest.newBuilder(URI.create(endpoint))
                    .timeout(Duration.ofSeconds(timeoutSeconds))
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8));
            if (token != null && !token.isBlank()) {
                req.header("Authorization", "Bearer " + token.trim());
            }
            if (Player2Api.online(endpoint) && !Player2.GAME_ID.isEmpty()) {
                req.header("player2-game-key", Player2.GAME_ID);
            }
            HttpResponse<String> res = HTTP.send(req.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (res.statusCode() / 100 != 2) {
                throw new LlmException(res.statusCode(), shortError(res.body()));
            }
            return JsonParser.parseString(res.body()).getAsJsonObject();
        } catch (LlmException e) {
            throw e;
        } catch (Exception e) {
            throw new LlmException(0, e.getClass().getSimpleName() + (e.getMessage() == null ? "" : ": " + e.getMessage()));
        }
    }

    private static String shortError(String body) {
        try {
            JsonObject o = JsonParser.parseString(body).getAsJsonObject();
            if (o.has("error")) {
                var err = o.get("error");
                if (err.isJsonObject() && err.getAsJsonObject().has("message")) {
                    return err.getAsJsonObject().get("message").getAsString();
                }
                return err.toString();
            }
        } catch (Exception ignored) {
            // not JSON
        }
        return body.length() > 300 ? body.substring(0, 300) : body;
    }

    private LlmClient() {
    }
}
