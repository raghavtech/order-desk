package com.orderdesk.system;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/** Whether Ollama answers, its version, and the models it has. Used by the system page and the start script. */
public final class OllamaStatus {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();

    public record Result(boolean reachable, String version, List<String> models, String error) {}

    private OllamaStatus() {}

    public static Result check(String baseUrl) {
        try {
            JsonNode v = get(baseUrl + "/api/version");
            JsonNode tags = get(baseUrl + "/api/tags");
            List<String> models = new ArrayList<>();
            for (JsonNode m : tags.path("models")) {
                models.add(m.path("name").asString());
            }
            return new Result(true, v.path("version").asString(), models, null);
        } catch (Exception e) {
            String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            return new Result(false, null, List.of(), "Can't reach Ollama at " + baseUrl + ": " + msg);
        }
    }

    private static JsonNode get(String url) throws Exception {
        HttpResponse<String> res = HTTP.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(3)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        if (res.statusCode() != 200) {
            throw new IllegalStateException("HTTP " + res.statusCode());
        }
        return JSON.readTree(res.body());
    }
}
