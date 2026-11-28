package com.orderdesk.ai;

import com.orderdesk.config.AppSettings;
import com.orderdesk.db.Json;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.net.ConnectException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Calls a local Ollama model for one JSON reply, constrained by a JSON schema, at temperature 0 so the same words
 * give the same answer. Models stay loaded for an hour, since loading one takes seconds a caller would hear.
 */
public class OllamaClient {
    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(3)).build();

    public record Reply(String content, long millis, long promptTokens, long outputTokens) {}

    public static class Failure extends RuntimeException {
        public Failure(String message, Throwable cause) {
            super(message, cause);
        }
    }

    public Reply chatJson(AppSettings.Ollama cfg, String model, String system, String user, Object schema, int maxTokens, Duration timeout) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("model", model);
        payload.put("stream", false);
        payload.put("format", schema == null ? "json" : schema);
        payload.put("keep_alive", "1h");
        payload.put("options", Map.of("temperature", 0, "num_ctx", 4096, "num_predict", maxTokens));
        payload.put("messages", List.of(Map.of("role", "system", "content", system), Map.of("role", "user", "content", user)));
        HttpRequest req = HttpRequest.newBuilder(URI.create(cfg.baseUrl + "/api/chat")).timeout(timeout)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(Json.write(payload))).build();
        long started = System.currentTimeMillis();
        try {
            HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() != 200) {
                throw new Failure("Ollama returned HTTP " + res.statusCode() + ": " + res.body(), null);
            }
            JsonNode n = Json.MAPPER.readTree(res.body());
            Reply r = new Reply(n.path("message").path("content").asString(""), System.currentTimeMillis() - started,
                    n.path("prompt_eval_count").asLong(), n.path("eval_count").asLong());
            if (System.getProperty("orderdesk.llm.debug") != null) {
                System.out.printf("LLM %s: %d ms, prompt %d tok (%d ms), output %d tok (%d ms)%n", model, r.millis(), r.promptTokens(),
                        n.path("prompt_eval_duration").asLong() / 1_000_000, r.outputTokens(), n.path("eval_duration").asLong() / 1_000_000);
            }
            return r;
        } catch (HttpTimeoutException e) {
            throw new Failure("The model took longer than " + timeout.toSeconds() + " seconds.", e);
        } catch (ConnectException e) {
            throw new Failure("Can't reach Ollama at " + cfg.baseUrl + ".", e);
        } catch (IOException e) {
            throw new Failure("Lost the connection to Ollama: " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Failure("Interrupted", e);
        }
    }

    /** Loads the model now, so the first caller doesn't wait for it. */
    public void warm(AppSettings.Ollama cfg, String model) {
        try {
            chatJson(cfg, model, "Reply with JSON.", "{}", null, 1, Duration.ofSeconds(60));
        } catch (Failure ignored) {
            // Not running yet; the first real call will say so.
        }
    }
}
