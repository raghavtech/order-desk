package com.orderdesk.call;

import com.orderdesk.config.AppSettings;
import com.orderdesk.db.Json;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The local voice service: speech to text and text to speech. Audio passes through in memory. Only a loopback
 * address is accepted, so call audio can't be sent off the machine by a settings change.
 */
@Component
public class VoiceClient {
    private static final Pattern ORDER_NUMBER = Pattern.compile("(?i)\\b(order number is|order) (\\d{2,4})\\b");
    private static final Pattern CLOCK = Pattern.compile("\\b(\\d{1,2}):(\\d{2}) ?(AM|PM)\\b");
    private static final Pattern LAST_DIGITS = Pattern.compile("(?i)\\b(ending in) (\\d{3,4})\\b");

    /**
     * @param logprob  Whisper's average log probability per token, about -0.2 when clear; null when nothing was said
     * @param noSpeech how likely the audio was only noise, 0 to 1
     */
    public record Heard(String text, Double logprob, double noSpeech, String language, long millis) {
        public boolean unclear(double minConfidence) {
            if (text.isBlank() || noSpeech > 0.6) {
                return true;
            }
            // A one- or two-word answer ("Yes!") scores low on a phone line even when it's clear, so the common short
            // answers get a lower bar.
            double bar = shortAnswer(text) ? Math.min(minConfidence, -1.6) : minConfidence;
            return logprob != null && logprob < bar;
        }

        static boolean shortAnswer(String text) {
            Gloss gloss = Gloss.of(Indic.language(text));
            if (gloss != null) {
                text = gloss.english(text, null);
            }
            String n = Words.normalize(text);
            return n.split(" ").length <= 3 && (Words.yes(text) || Words.no(text) || Words.matches(Words.DONE, text)
                    || Words.matches(Words.ASAP, text) || Words.matches(Words.NONE, text));
        }
    }

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    private volatile long checkedAt;
    private volatile boolean up;

    /** Whether the voice service answers; checked at most every 5 seconds. */
    public boolean available(AppSettings.Phone cfg) {
        long now = System.currentTimeMillis();
        if (now - checkedAt > 5000) {
            try {
                up = http.send(HttpRequest.newBuilder(uri(cfg, "/health")).timeout(Duration.ofSeconds(2)).GET().build(),
                        HttpResponse.BodyHandlers.discarding()).statusCode() == 200;
            } catch (IOException | RuntimeException e) {
                up = false;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                up = false;
            }
            checkedAt = now;
        }
        return up;
    }

    /**
     * @param vocabulary words to expect, such as the menu's dish names, which help recognition
     */
    public Heard transcribe(AppSettings.Phone cfg, byte[] audio, String contentType, String language, String vocabulary) {
        return transcribe(cfg, audio, contentType, language, List.of(language), vocabulary);
    }

    /**
     * @param language  the call's language so far
     * @param languages the languages the shop has turned on; with more than one, the voice service detects which one
     *                  was spoken, and {@link Heard#language()} says which
     */
    public Heard transcribe(AppSettings.Phone cfg, byte[] audio, String contentType, String language, List<String> languages,
                            String vocabulary) {
        String q = "?language=" + URLEncoder.encode(language, StandardCharsets.UTF_8)
                + "&languages=" + URLEncoder.encode(String.join(",", languages), StandardCharsets.UTF_8);
        HttpRequest req = HttpRequest.newBuilder(uri(cfg, "/stt" + q)).timeout(Duration.ofSeconds(30))
                .header("Content-Type", contentType == null ? "application/octet-stream" : contentType)
                .header("X-Vocabulary", URLEncoder.encode(vocabulary == null ? "" : vocabulary, StandardCharsets.UTF_8))
                .POST(HttpRequest.BodyPublishers.ofByteArray(audio)).build();
        JsonNode n = Json.MAPPER.readTree(send(req, HttpResponse.BodyHandlers.ofString()));
        JsonNode lp = n.path("logprob");
        return new Heard(n.path("text").asString("").strip(), lp.isNumber() ? lp.asDouble() : null, n.path("noSpeech").asDouble(0),
                n.path("language").asString(language), n.path("millis").asLong(0));
    }

    public byte[] speak(AppSettings.Phone cfg, String text) {
        return speak(cfg, text, "en");
    }

    /** The voice for a language: the English voice, or the one chosen for that language. */
    public static String voiceFor(AppSettings.Phone cfg, String language) {
        if (language == null || language.equals("en")) {
            return cfg.voice;
        }
        String v = cfg.voices.get(language);
        return v != null && !v.isBlank() ? v : AppSettings.Phone.DEFAULT_VOICES.getOrDefault(language, cfg.voice);
    }

    public byte[] speak(AppSettings.Phone cfg, String text, String language) {
        HttpRequest req = HttpRequest.newBuilder(uri(cfg, "/tts")).timeout(Duration.ofSeconds(30))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(Json.write(Map.of("text", speakable(text), "voice", voiceFor(cfg, language),
                        "speed", cfg.voiceSpeed)))).build();
        return send(req, HttpResponse.BodyHandlers.ofByteArray());
    }

    /**
     * A reply split into sentences, so the first can play while the rest are made. Very short sentences join the next
     * one, which sounds more natural than a pause after "Okay."
     */
    public static List<String> parts(String text) {
        List<String> out = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (String s : text.strip().split("(?<=[.!?])\\s+(?=[\"A-Z0-9$\\p{IsTelugu}\\p{IsTamil}])")) {
            if (!current.isEmpty()) {
                current.append(' ');
            }
            current.append(s);
            if (current.length() >= 25 || nextChangesScript(text, s)) {
                out.add(current.toString());
                current.setLength(0);
            }
        }
        if (!current.isEmpty()) {
            if (out.isEmpty()) {
                out.add(current.toString());
            } else {
                out.set(out.size() - 1, out.get(out.size() - 1) + " " + current);
            }
        }
        return out;
    }

    /** Whether the sentence after this one is in another script, so it's spoken separately, in its own voice. */
    private static boolean nextChangesScript(String text, String sentence) {
        int at = text.indexOf(sentence);
        String rest = at < 0 ? "" : text.substring(at + sentence.length()).strip();
        if (rest.isEmpty()) {
            return false;
        }
        String next = rest.split("(?<=[.!?])\\s+", 2)[0];
        return !java.util.Objects.equals(Indic.language(sentence), Indic.language(next));
    }

    /**
     * The language to speak a sentence in: Telugu or Tamil if it's written in that script, else the call's language.
     * The language menu has a sentence in each language; everything else is all in the call's language.
     */
    public static String languageOf(String sentence, String callLanguage) {
        String script = Indic.language(sentence);
        if (script != null) {
            return script;
        }
        // The English line of the menu, when the shop greets in another language.
        return sentence.startsWith("For English, press") ? "en" : callLanguage;
    }

    /** Order numbers and the last digits of a phone number are read digit by digit, the way a person says them. */
    static String speakable(String text) {
        String t = replace(ORDER_NUMBER, text);
        t = replace(LAST_DIGITS, t);
        // "6:20 PM" is read as "six twenty PM", and "7:00 PM" as "seven PM".
        Matcher m = CLOCK.matcher(t);
        StringBuilder b = new StringBuilder();
        while (m.find()) {
            String spoken = m.group(1) + (m.group(2).equals("00") ? "" : m.group(2).startsWith("0") ? " oh " + m.group(2).charAt(1) : " " + m.group(2))
                    + " " + (m.group(3).equals("PM") ? "P M" : "A M");
            m.appendReplacement(b, Matcher.quoteReplacement(spoken));
        }
        m.appendTail(b);
        return b.toString();
    }

    private static String replace(Pattern p, String text) {
        Matcher m = p.matcher(text);
        StringBuilder b = new StringBuilder();
        while (m.find()) {
            m.appendReplacement(b, Matcher.quoteReplacement(m.group(1) + " " + String.join(" ", m.group(2).split(""))));
        }
        m.appendTail(b);
        return b.toString();
    }

    private <T> T send(HttpRequest req, HttpResponse.BodyHandler<T> handler) {
        try {
            HttpResponse<T> res = http.send(req, handler);
            if (res.statusCode() != 200) {
                throw new IllegalArgumentException("The voice service couldn't process that (HTTP " + res.statusCode() + ").");
            }
            return res.body();
        } catch (IOException e) {
            up = false;
            throw new IllegalStateException("The voice service isn't running. Start it with voice/voice.sh start.", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted", e);
        }
    }

    private static URI uri(AppSettings.Phone cfg, String path) {
        URI base = URI.create(cfg.voiceUrl.replaceAll("/+$", ""));
        String host = base.getHost();
        if (host == null || !(host.equals("127.0.0.1") || host.equals("localhost") || host.equals("[::1]") || host.equals("::1"))) {
            throw new IllegalStateException("The voice service must run on this machine (127.0.0.1).");
        }
        return URI.create(base + path);
    }
}
