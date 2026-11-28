package com.orderdesk.phone;

import com.orderdesk.call.VoiceClient;
import com.orderdesk.config.AppSettings;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.net.CookieManager;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The phone line end to end, against a simulated Twilio: signed webhooks, the media stream with its token, speech
 * found in the audio, the conversation, the order, the recording, the "ready" text, and a handoff to the desk phone.
 * Speech recognition and synthesis are faked (the voice service isn't needed); everything else is real.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class PhoneLineTest {
    static final JsonMapper JSON = JsonMapper.builder().build();
    static final String TOKEN = "test-auth-token";
    static final String PUBLIC = "https://shop.example";
    static final Path data;

    static {
        try {
            data = Files.createTempDirectory("orderdesk-phone");
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("orderdesk.data-dir", () -> data.toString());
    }

    /** What the caller "says": each utterance the listener finds is transcribed as the next line. */
    static final LinkedBlockingQueue<String> SCRIPT = new LinkedBlockingQueue<>();
    static final List<String[]> SMS = new CopyOnWriteArrayList<>();
    static final List<String> REDIRECTS = new CopyOnWriteArrayList<>();
    static volatile boolean voiceUp = true;

    @TestConfiguration
    static class Fakes {
        @Bean
        @Primary
        VoiceClient fakeVoice() {
            return new VoiceClient() {
                @Override
                public boolean available(AppSettings.Phone cfg) {
                    return voiceUp;
                }

                @Override
                public Heard transcribe(AppSettings.Phone cfg, byte[] audio, String type, String language,
                                        java.util.List<String> languages, String vocabulary) {
                    String next = SCRIPT.poll();
                    return new Heard(next == null ? "" : next, -0.2, 0.0, "en", 5);
                }

                @Override
                public byte[] speak(AppSettings.Phone cfg, String text, String language) {
                    // 0.2 s of quiet tone at 24 kHz, as the voice service would return speech.
                    short[] pcm = new short[4800];
                    for (int i = 0; i < pcm.length; i++) {
                        pcm[i] = (short) (200 * Math.sin(i / 10.0));
                    }
                    return Audio.wav(pcm, 24000, 1);
                }
            };
        }

        @Bean
        @Primary
        Twilio fakeTwilio() {
            return new Twilio() {
                @Override
                public String sendSms(AppSettings.Twilio cfg, String to, String body) {
                    SMS.add(new String[] {to, body});
                    return "SM1";
                }

                @Override
                public void redirect(AppSettings.Twilio cfg, String callSid, String twiml) {
                    REDIRECTS.add(callSid + " " + twiml);
                }
            };
        }
    }

    @LocalServerPort
    int port;

    @Autowired
    com.orderdesk.config.SettingsService settingsService;

    final HttpClient owner = HttpClient.newBuilder().cookieHandler(new CookieManager()).build();

    JsonNode api(String method, String path, Object body) throws Exception {
        var b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).header("Content-Type", "application/json")
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
        var res = owner.send(b.build(), HttpResponse.BodyHandlers.ofString());
        assertThat(res.statusCode()).as(method + " " + path + ": " + res.body()).isLessThan(300);
        return res.body().isEmpty() ? null : JSON.readTree(res.body());
    }

    /** A webhook as Twilio sends it: form-encoded, signed for the public URL. */
    HttpResponse<String> webhook(String pathAndQuery, Map<String, String> params, boolean signed) throws Exception {
        String sig = TwilioSignature.sign(signed ? TOKEN : "wrong", PUBLIC + pathAndQuery, params);
        String body = params.entrySet().stream().map(e -> URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8) + "="
                + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8)).collect(Collectors.joining("&"));
        var req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + pathAndQuery))
                .header("Content-Type", "application/x-www-form-urlencoded").header("X-Twilio-Signature", sig)
                .POST(HttpRequest.BodyPublishers.ofString(body)).build();
        return HttpClient.newHttpClient().send(req, HttpResponse.BodyHandlers.ofString());
    }

    @BeforeAll
    void setUp() throws Exception {
        api("POST", "/api/setup", Map.of("shopName", "Spice Route", "ownerName", "Asha", "username", "asha", "password", "curry-leaf-42"));
        api("POST", "/api/menu/sample", null);
        ObjectNode s = (ObjectNode) api("GET", "/api/settings", null);
        ObjectNode t = (ObjectNode) s.get("twilio");
        t.put("enabled", true);
        t.put("accountSid", "AC" + "0123456789abcdef".repeat(2));
        t.put("authToken", TOKEN);
        t.put("phoneNumber", "+15550100200");
        t.put("publicUrl", PUBLIC);
        t.put("transferNumber", "+15550100999");
        api("PUT", "/api/settings", s);
        ObjectNode back = (ObjectNode) api("GET", "/api/settings", null);
        assertThat(back.get("twilio").get("authToken").asString()).isEqualTo("••••oken");
        // Saving the masked token back keeps the real one.
        api("PUT", "/api/settings", back);
    }

    /** Twilio's side of one call's media stream. */
    class SimCall implements WebSocket.Listener {
        final String callSid;
        WebSocket ws;
        final StringBuilder partial = new StringBuilder();
        final ConcurrentLinkedQueue<String> marks = new ConcurrentLinkedQueue<>();
        volatile int audioBytes;
        volatile boolean closed;

        SimCall(String callSid) {
            this.callSid = callSid;
        }

        void connect(String token) throws Exception {
            ws = HttpClient.newHttpClient().newWebSocketBuilder().buildAsync(URI.create("ws://127.0.0.1:" + port + "/twilio/media"), this).get();
            send(Map.of("event", "connected", "protocol", "Call", "version", "1.0.0"));
            send(Map.of("event", "start", "sequenceNumber", "1", "streamSid", "MZ" + callSid, "start",
                    Map.of("streamSid", "MZ" + callSid, "callSid", callSid, "accountSid", "AC1", "tracks", List.of("inbound"),
                            "customParameters", Map.of("token", token), "mediaFormat", Map.of("encoding", "audio/x-mulaw", "sampleRate", 8000, "channels", 1))));
        }

        void send(Map<String, Object> m) {
            ws.sendText(JSON.writeValueAsString(m), true).join();
        }

        /** The caller says something: a second of speech, then a pause. Silence before it lets the line settle. */
        void say(String text) {
            SCRIPT.add(text);
            byte[] quiet = new byte[160];
            java.util.Arrays.fill(quiet, (byte) 0xFF);
            short[] tone = new short[160];
            for (int i = 0; i < 160; i++) {
                tone[i] = (short) (8000 * Math.sin(i / 2.5));
            }
            byte[] loud = Audio.encode(tone);
            for (int i = 0; i < 10; i++) frame(quiet);
            for (int i = 0; i < 50; i++) frame(loud);
            for (int i = 0; i < 45; i++) frame(quiet);
        }

        void frame(byte[] mulaw) {
            send(Map.of("event", "media", "streamSid", "MZ" + callSid, "media", Map.of("track", "inbound", "payload", Base64.getEncoder().encodeToString(mulaw))));
        }

        @Override
        public CompletionStage<?> onText(WebSocket w, CharSequence data, boolean last) {
            partial.append(data);
            if (last) {
                JsonNode m = JSON.readTree(partial.toString());
                partial.setLength(0);
                switch (m.path("event").asString("")) {
                    case "media" -> audioBytes += Base64.getDecoder().decode(m.path("media").path("payload").asString("")).length;
                    // Twilio echoes a mark back once the audio before it has played.
                    case "mark" -> send(Map.of("event", "mark", "streamSid", "MZ" + callSid, "mark", Map.of("name", m.path("mark").path("name").asString(""))));
                    default -> { }
                }
            }
            w.request(1);
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public CompletionStage<?> onClose(WebSocket w, int status, String reason) {
            closed = true;
            return CompletableFuture.completedFuture(null);
        }
    }

    String token(HttpResponse<String> twiml) {
        String body = twiml.body();
        assertThat(body).contains("<Stream url=\"wss://shop.example/twilio/media\">");
        return body.replaceAll("(?s).*name=\"token\" value=\"([^\"]+)\".*", "$1");
    }

    static void await(BooleanSupplier ok, String what) throws InterruptedException {
        for (int i = 0; i < 100; i++) {
            if (ok.getAsBoolean()) {
                return;
            }
            Thread.sleep(100);
        }
        throw new AssertionError("Timed out waiting for " + what);
    }

    JsonNode liveCall() throws Exception {
        JsonNode live = api("GET", "/api/calls/live", null);
        return live.isEmpty() ? null : live.get(0);
    }

    String lastAssistant(JsonNode call) {
        String out = null;
        for (JsonNode t : call.path("turns")) {
            if (t.path("speaker").asString("").equals("AI")) {
                out = t.path("text").asString("");
            }
        }
        return out;
    }

    /** The caller says it; waits for the assistant's next words and returns them. */
    String turn(SimCall sim, String text) throws Exception {
        JsonNode before = liveCall();
        int n = before == null ? 0 : before.path("turns").size();
        sim.say(text);
        await(() -> {
            try {
                JsonNode c = api("GET", "/api/call-records", null).get(0);
                return c.path("turns").asInt() >= n + 2;
            } catch (Exception e) {
                return false;
            }
        }, "a reply to \"" + text + "\"");
        JsonNode rec = api("GET", "/api/call-records/" + api("GET", "/api/call-records", null).get(0).path("id").asString(), null);
        String last = null;
        for (JsonNode t : rec.path("turns")) {
            if (t.path("speaker").asString("").equals("AI")) {
                last = t.path("text").asString("");
            }
        }
        return last;
    }

    /** The caller presses a key; waits for the assistant's next words (after the "Language: …" note) and returns them. */
    String press(SimCall sim, String digit) throws Exception {
        int n = liveCall().path("turns").size();
        sim.send(Map.of("event", "dtmf", "streamSid", "MZ" + sim.callSid, "sequenceNumber", "9",
                "dtmf", Map.of("track", "inbound_track", "digit", digit)));
        await(() -> {
            try {
                return api("GET", "/api/call-records", null).get(0).path("turns").asInt() >= n + 3;
            } catch (Exception e) {
                return false;
            }
        }, "a reply to pressing " + digit);
        return lastAssistant(liveCall());
    }

    @Test
    @Order(1)
    void unsignedWebhooksAreRefused() throws Exception {
        assertThat(webhook("/twilio/voice", Map.of("CallSid", "CA0", "From", "+15552013344"), false).statusCode()).isEqualTo(403);
    }

    @Test
    @Order(2)
    void aWholeOrderByPhone() throws Exception {
        HttpResponse<String> twiml = webhook("/twilio/voice", Map.of("CallSid", "CA1", "From", "+15552013344", "To", "+15550100200"), true);
        assertThat(twiml.statusCode()).isEqualTo(200);
        SimCall sim = new SimCall("CA1");
        sim.connect(token(twiml));
        await(() -> sim.audioBytes > 0, "the greeting");
        assertThat(lastAssistant(liveCall())).contains("For English, press or say 1.").contains("తెలుగు కోసం 2").contains("தமிழுக்கு 3");
        assertThat(press(sim, "1")).startsWith("This is the automated assistant");
        assertThat(turn(sim, "hi can I get two garlic naan and a mango lassi")).isEqualTo("2 garlic naan and 1 mango lassi. Anything else?");
        assertThat(turn(sim, "that's all")).isEqualTo("What name should I put the order under?");
        assertThat(turn(sim, "Sam")).contains("ending in 3344");
        assertThat(turn(sim, "yes")).contains("allergy");
        assertThat(turn(sim, "no")).contains("as soon as possible");
        assertThat(turn(sim, "asap")).contains("Shall I place the order?");
        assertThat(turn(sim, "yes")).startsWith("Your order number is 101");
        assertThat(turn(sim, "no thanks")).contains("Goodbye");
        // The server hangs up once the goodbye has played.
        await(() -> sim.closed, "the hang-up");

        JsonNode order = api("GET", "/api/orders", null).get(0);
        assertThat(order.path("channel").asString()).isEqualTo("AI_PHONE");
        assertThat(order.path("customerName").asString()).isEqualTo("Sam");
        JsonNode rec = api("GET", "/api/call-records", null).get(0);
        assertThat(rec.path("channel").asString()).isEqualTo("PHONE");
        assertThat(rec.path("outcome").asString()).isEqualTo("ORDER");
        await(() -> {
            try {
                return !api("GET", "/api/call-records", null).get(0).path("recording").isNull();
            } catch (Exception e) {
                return false;
            }
        }, "the recording");
        String id = api("GET", "/api/call-records", null).get(0).path("id").asString();
        var res = owner.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/call-records/" + id + "/recording")).build(),
                HttpResponse.BodyHandlers.ofByteArray());
        assertThat(res.statusCode()).isEqualTo(200);
        Audio.Pcm wav = Audio.readWav(res.body());
        assertThat(wav.rate()).isEqualTo(8000);
        assertThat(wav.samples().length).isGreaterThan(8000 * 5);
        assertThat(api("GET", "/api/audit", null).toString()).contains("recording.play");

        // The kitchen finishes it: the customer gets a text.
        String orderId = order.path("id").asString();
        api("POST", "/api/orders/" + orderId + "/actions", Map.of("action", "READY"));
        await(() -> !SMS.isEmpty(), "the ready text");
        assertThat(SMS.get(0)[0]).isEqualTo("+15552013344");
        assertThat(SMS.get(0)[1]).isEqualTo("Hi Sam, your order #101 from Spice Route is ready for pickup. Reply STOP to stop texts.");
        await(() -> {
            try {
                return !api("GET", "/api/orders/" + orderId, null).path("readySmsAt").isNull();
            } catch (Exception e) {
                return false;
            }
        }, "the text recorded on the order");
    }

    @Test
    @Order(3)
    void aHandoffRingsTheDeskPhoneAndNoAnswerMeansACallback() throws Exception {
        SimCall sim = new SimCall("CA2");
        sim.connect(token(webhook("/twilio/voice", Map.of("CallSid", "CA2", "From", "+15558701102"), true)));
        await(() -> sim.audioBytes > 0, "the greeting");
        assertThat(press(sim, "1")).startsWith("This is the automated assistant");
        assertThat(turn(sim, "can I speak to a person")).isEqualTo("Let me get someone for you. Please hold on.");
        await(() -> !REDIRECTS.isEmpty(), "the transfer to the desk phone");
        assertThat(REDIRECTS.get(0)).startsWith("CA2 ").contains("<Dial timeout=\"30\"").contains(">+15550100999</Dial>")
                .contains("action=\"https://shop.example/twilio/dial-done?call=");
        String callId = REDIRECTS.get(0).replaceAll(".*dial-done\\?call=([^\"]+)\".*", "$1");
        HttpResponse<String> after = webhook("/twilio/dial-done?call=" + callId, Map.of("CallSid", "CA2", "DialCallStatus", "no-answer"), true);
        assertThat(after.body()).contains("<Say voice=\"alice\">Sorry, everyone's busy right now.").contains("ending in 1102");
        assertThat(api("GET", "/api/callbacks", null).toString()).contains("+15558701102");
    }

    @Test
    @Order(4)
    void withoutTheVoiceServiceCallsRingStraightThrough() throws Exception {
        voiceUp = false;
        try {
            Thread.sleep(5100);
            String twiml = webhook("/twilio/voice", Map.of("CallSid", "CA3", "From", "+15550000001"), true).body();
            assertThat(twiml).contains("<Dial timeout=\"25\">+15550100999</Dial>").doesNotContain("<Stream");
        } finally {
            voiceUp = true;
        }
    }

    @Test
    @Order(5)
    void stopTextsAreHonoured() throws Exception {
        assertThat(webhook("/twilio/sms", Map.of("From", "+15552013344", "Body", "STOP"), true).body()).contains("<Response/>");
        SMS.clear();
        String id = api("POST", "/api/orders", Map.of("customerName", "Sam", "phone", "+15552013344", "channel", "STAFF_PHONE",
                "lines", List.of(Map.of("itemId", api("GET", "/api/menu", null).path("items").get(0).path("id").asString(), "qty", 1, "modifierIds", List.of()))))
                .path("id").asString();
        api("POST", "/api/orders/" + id + "/actions", Map.of("action", "READY"));
        await(() -> {
            try {
                return api("GET", "/api/orders/" + id + "/history", null).toString().contains("text failed");
            } catch (Exception e) {
                return false;
            }
        }, "the skipped text");
        assertThat(SMS).isEmpty();
        assertThat(webhook("/twilio/sms", Map.of("From", "+15552013344", "Body", "hello?"), true).body()).contains("<Message>");
    }
}
