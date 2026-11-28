package com.orderdesk.phone;

import com.orderdesk.config.AppSettings;
import com.orderdesk.db.Json;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;

/** Twilio's REST API over plain HTTPS, with the account SID and auth token from Settings. */
@Component
public class TwilioRest implements Twilio {
    private static final String API = "https://api.twilio.com/2010-04-01/Accounts/";
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    @Override
    public String sendSms(AppSettings.Twilio cfg, String to, String body) {
        Map<String, String> form = new LinkedHashMap<>();
        form.put("To", to);
        form.put("From", cfg.phoneNumber);
        form.put("Body", body);
        return Json.MAPPER.readTree(post(cfg, API + cfg.accountSid + "/Messages.json", form)).path("sid").asString("");
    }

    @Override
    public void redirect(AppSettings.Twilio cfg, String callSid, String twiml) {
        post(cfg, API + cfg.accountSid + "/Calls/" + callSid + ".json", Map.of("Twiml", twiml));
    }

    private String post(AppSettings.Twilio cfg, String url, Map<String, String> form) {
        String body = form.entrySet().stream()
                .map(e -> URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8) + "=" + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&"));
        String auth = Base64.getEncoder().encodeToString((cfg.accountSid + ":" + cfg.authToken).getBytes(StandardCharsets.UTF_8));
        HttpRequest req = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(15))
                .header("Authorization", "Basic " + auth).header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build();
        try {
            HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() / 100 != 2) {
                String msg = Json.MAPPER.readTree(res.body()).path("message").asString("HTTP " + res.statusCode());
                throw new IllegalStateException("Twilio refused: " + msg);
            }
            return res.body();
        } catch (IOException e) {
            throw new IllegalStateException("Couldn't reach Twilio: " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted", e);
        }
    }
}
