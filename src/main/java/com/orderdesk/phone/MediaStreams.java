package com.orderdesk.phone;

import com.orderdesk.call.CallService;
import com.orderdesk.call.VoiceClient;
import com.orderdesk.config.AppSettings;
import com.orderdesk.config.SettingsService;
import com.orderdesk.db.Json;
import com.orderdesk.menu.Menu;
import com.orderdesk.menu.MenuService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import tools.jackson.databind.JsonNode;

import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.ZoneId;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * Twilio's media streams: one WebSocket per phone call, carrying the caller's audio in and the assistant's out.
 * Twilio's stream URL can't carry a query string, so the incoming-call webhook issues a one-time token that comes
 * back as a stream parameter; a stream without a valid token is closed at once.
 */
@Component
public class MediaStreams extends TextWebSocketHandler {
    private static final Logger log = LoggerFactory.getLogger(MediaStreams.class);
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final long TOKEN_LIFE = 60_000;

    record Ticket(String locationId, String callSid, String from, long expires) {}

    private final Map<String, Ticket> tickets = new ConcurrentHashMap<>();
    private final Map<String, PhoneSession> sessions = new ConcurrentHashMap<>();
    /** Spoken phrases, so the greeting and "Anything else?" don't wait for speech synthesis. */
    private final Map<String, byte[]> speech = java.util.Collections.synchronizedMap(new LinkedHashMap<>(256, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, byte[]> e) {
            return size() > 300;
        }
    });

    private final CallService calls;
    private final VoiceClient voice;
    private final Twilio twilio;
    private final SettingsService settings;
    private final MenuService menus;
    private final com.orderdesk.db.Locations locations;

    public MediaStreams(CallService calls, VoiceClient voice, Twilio twilio, SettingsService settings, MenuService menus,
                        com.orderdesk.db.Locations locations) {
        this.locations = locations;
        this.calls = calls;
        this.voice = voice;
        this.twilio = twilio;
        this.settings = settings;
        this.menus = menus;
    }

    /**
     * Makes the assistant's fixed phrases ahead of time, so the greeting and the usual questions play at once on the
     * first call. Runs in the background when the app starts, if the phone line is on.
     */
    @org.springframework.context.event.EventListener(org.springframework.boot.context.event.ApplicationReadyEvent.class)
    public void warm() {
        Thread t = new Thread(() -> locations.primary().ifPresent(loc -> {
            AppSettings cfg = settings.get(loc.id());
            if (!cfg.twilio.enabled || !voice.available(cfg.phone)) {
                return;
            }
            String language = cfg.languages.greeting;
            com.orderdesk.call.Phrases say = com.orderdesk.call.Phrases.of(language);
            // The language menu, each line in its own voice.
            PhoneSession.Context menu = context(loc.id());
            java.util.List<String> offered = com.orderdesk.call.Phrases.SUPPORTED.stream().filter(cfg.languages.enabled::contains).toList();
            for (int i = 0; offered.size() > 1 && i < offered.size(); i++) {
                com.orderdesk.call.Phrases p = com.orderdesk.call.Phrases.of(offered.get(i));
                for (String line : java.util.List.of(p.languageIntro(cfg.business.name, cfg.recording.enabled), p.languageOption(i + 1),
                        p.welcome(cfg.recording.enabled))) {
                    for (String part : VoiceClient.parts(line)) {
                        try {
                            menu.speech(part, VoiceClient.languageOf(part, offered.get(i)));
                        } catch (RuntimeException e) {
                            return;
                        }
                    }
                }
            }
            java.util.List<String> lines = java.util.List.of(say.greeting(cfg.business.name, cfg.recording.enabled), say.anythingElse(),
                    say.whatToOrder(), say.askName(), say.askAllergy(), say.askTime(), say.askPhone(), say.handoff(), say.notCaught(),
                    say.goodbye(cfg.business.name), say.readBackAgain(), say.whatToChange());
            PhoneSession.Context ctx = context(loc.id());
            for (String line : lines) {
                for (String part : VoiceClient.parts(line)) {
                    try {
                        ctx.speech(part, language);
                    } catch (RuntimeException e) {
                        return;
                    }
                }
            }
            log.info("Made {} of the assistant's phrases ahead of time", speech.size());
        }), "warm-speech");
        t.setDaemon(true);
        t.start();
    }

    /** A one-time token for the stream of a call Twilio is about to connect. */
    public String ticket(String locationId, String callSid, String from) {
        long now = System.currentTimeMillis();
        tickets.values().removeIf(t -> t.expires() < now);
        byte[] raw = new byte[24];
        RANDOM.nextBytes(raw);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        tickets.put(token, new Ticket(locationId, callSid, from, now + TOKEN_LIFE));
        return token;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession ws) {
        ws.setTextMessageSizeLimit(256 * 1024);
    }

    @Override
    protected void handleTextMessage(WebSocketSession raw, TextMessage message) {
        JsonNode m = Json.MAPPER.readTree(message.getPayload());
        String event = m.path("event").asString("");
        switch (event) {
            case "start" -> start(raw, m.path("start"));
            case "media" -> {
                PhoneSession s = sessions.get(raw.getId());
                if (s != null && "inbound".equals(m.path("media").path("track").asString("inbound"))) {
                    s.media(m.path("media").path("payload").asString(""));
                }
            }
            case "mark" -> {
                PhoneSession s = sessions.get(raw.getId());
                if (s != null) {
                    s.mark(m.path("mark").path("name").asString(""));
                }
            }
            case "dtmf" -> {
                // Twilio sends the caller's keypresses on a bidirectional stream.
                PhoneSession s = sessions.get(raw.getId());
                if (s != null) {
                    s.keypress(m.path("dtmf").path("digit").asString(""));
                }
            }
            case "stop" -> {
                PhoneSession s = sessions.remove(raw.getId());
                if (s != null) {
                    s.stopped();
                }
            }
            default -> { }
        }
    }

    private void start(WebSocketSession raw, JsonNode start) {
        String token = start.path("customParameters").path("token").asString("");
        Ticket t = tickets.remove(token);
        if (t == null || t.expires() < System.currentTimeMillis() || !t.callSid().equals(start.path("callSid").asString(""))) {
            log.warn("Refused a media stream without a valid token");
            try {
                raw.close(CloseStatus.POLICY_VIOLATION);
            } catch (Exception ignored) {
                // Closing anyway.
            }
            return;
        }
        WebSocketSession ws = new ConcurrentWebSocketSessionDecorator(raw, 10_000, 2 * 1024 * 1024);
        PhoneSession s = new PhoneSession(ws, context(t.locationId()), start.path("streamSid").asString(""), t.callSid());
        sessions.put(raw.getId(), s);
        s.begin(t.locationId(), t.from());
    }

    @Override
    public void afterConnectionClosed(WebSocketSession ws, CloseStatus status) {
        PhoneSession s = sessions.remove(ws.getId());
        if (s != null) {
            s.stopped();
        }
    }

    private PhoneSession.Context context(String locationId) {
        return new PhoneSession.Context() {
            @Override public CallService calls() { return calls; }
            @Override public VoiceClient voice() { return voice; }
            @Override public Twilio twilio() { return twilio; }
            @Override public Supplier<AppSettings> settings() { return () -> settings.get(locationId); }
            @Override public Path recordingsDir() { return settings.recordingsDir(locationId); }
            @Override public ZoneId zone() { return settings.zone(locationId); }

            @Override
            public String vocabulary() {
                Menu m = menus.get(locationId);
                String v = "Takeaway phone order. " + m.items().stream().map(Menu.Item::name).collect(Collectors.joining(", ")) + ". "
                        + m.groups().stream().flatMap(g -> g.modifiers().stream()).map(Menu.Modifier::name).distinct().collect(Collectors.joining(", "));
                return v.length() > 800 ? v.substring(0, 800) : v;
            }

            @Override
            public byte[] speech(String text, String language) {
                AppSettings.Phone p = settings.get(locationId).phone;
                String key = VoiceClient.voiceFor(p, language) + "|" + p.voiceSpeed + "|" + text;
                byte[] cached = speech.get(key);
                if (cached != null) {
                    return cached;
                }
                byte[] mulaw = Audio.wavToMulaw8k(voice.speak(p, text, language));
                speech.put(key, mulaw);
                return mulaw;
            }
        };
    }

    public int active() {
        return sessions.size();
    }
}
