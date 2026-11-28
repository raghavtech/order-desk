package com.orderdesk.phone;

import com.orderdesk.call.CallService;
import com.orderdesk.call.VoiceClient;
import com.orderdesk.config.AppSettings;
import com.orderdesk.db.Json;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.io.IOException;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/**
 * One phone call's audio stream from Twilio. Caller audio is checked for speech; each utterance is transcribed and
 * handed to the call, and the assistant's replies are spoken back sentence by sentence. Talking over the assistant
 * stops it. Both sides are recorded when recording is on.
 */
final class PhoneSession implements Listener.Events, CallService.Sink {
    private static final Logger log = LoggerFactory.getLogger(PhoneSession.class);
    /** Audio is sent in one-second messages. */
    private static final int CHUNK = Audio.RATE;

    interface Context {
        CallService calls();

        VoiceClient voice();

        Twilio twilio();

        Supplier<AppSettings> settings();

        Path recordingsDir();

        ZoneId zone();

        String vocabulary();

        byte[] speech(String text, String language);
    }

    private final WebSocketSession ws;
    private final Context ctx;
    private final String streamSid;
    private final String callSid;
    private final Listener listener = new Listener(this);
    private final Recorder recorder = new Recorder();
    private static final java.util.concurrent.ScheduledExecutorService LATER = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "phone-timers");
        t.setDaemon(true);
        return t;
    });
    private volatile Thread worker;
    private final ExecutorService work = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "phone-call");
        t.setDaemon(true);
        worker = t;
        return t;
    });
    /** Marks sent and not yet played back; the assistant is speaking while any are outstanding. */
    private final Set<String> pending = ConcurrentHashMap.newKeySet();
    private final AtomicInteger marks = new AtomicInteger();
    /** Bumped by a barge-in, so speech queued before it is dropped. */
    private final AtomicInteger generation = new AtomicInteger();
    private volatile String callId;
    private volatile boolean closing;
    private volatile Runnable whenQuiet;

    PhoneSession(WebSocketSession ws, Context ctx, String streamSid, String callSid) {
        this.ws = ws;
        this.ctx = ctx;
        this.streamSid = streamSid;
        this.callSid = callSid;
    }

    void begin(String locationId, String from) {
        work.execute(() -> {
            try {
                callId = ctx.calls().startPhone(locationId, from, callSid, this).id();
            } catch (RuntimeException e) {
                log.error("Couldn't start the call {}", callSid, e);
                close();
            }
        });
    }

    String callId() {
        return callId;
    }

    // ---- From Twilio ----

    void media(String payload) {
        short[] pcm = Audio.decode(Base64.getDecoder().decode(payload));
        if (ctx.settings().get().recording.enabled) {
            recorder.caller(pcm);
        }
        if (!closing) {
            listener.frame(pcm, speaking());
        }
    }

    void mark(String name) {
        pending.remove(name);
        Runnable r = whenQuiet;
        if (pending.isEmpty() && r != null) {
            whenQuiet = null;
            work.execute(r);
        }
    }

    /** The stream ended: the caller hung up, or the call moved on to the desk phone. */
    void stopped() {
        closing = true;
        String id = callId;
        work.execute(() -> {
            if (id != null) {
                ctx.calls().phoneHungUp(id);
                saveRecording(id);
            }
        });
        work.shutdown();
    }

    // ---- Caller speech ----

    /** A key pressed on the caller's phone: handled like the digit said ("press 2 for Telugu"). */
    void keypress(String digit) {
        String id = callId;
        if (id == null || closing || !digit.matches("[0-9*#]")) {
            return;
        }
        bargeIn();
        work.execute(() -> {
            try {
                ctx.calls().sayOnPhone(id, digit, 0L, null);
            } catch (RuntimeException e) {
                log.warn("Keypress failed on call {}: {}", id, e.getMessage());
            }
        });
    }

    @Override
    public void bargeIn() {
        if (!speaking()) {
            return;
        }
        generation.incrementAndGet();
        pending.clear();
        recorder.cut();
        send(Map.of("event", "clear", "streamSid", streamSid));
    }

    @Override
    public void utterance(short[] pcm) {
        String id = callId;
        if (id == null || closing) {
            return;
        }
        work.execute(() -> {
            try {
                AppSettings cfg = ctx.settings().get();
                String now = ctx.calls().language(id);
                VoiceClient.Heard heard = ctx.voice().transcribe(cfg.phone, Audio.wav(pcm, Audio.RATE, 1), "audio/wav",
                        now == null ? cfg.languages.greeting : now, ctx.calls().hearing(id), ctx.vocabulary());
                if (heard.text().isBlank() || heard.text().matches("(?i)[\\s.,!?]*(thanks for watching|thank you)?[\\s.,!?]*")) {
                    return;
                }
                String text = heard.unclear(cfg.phone.minConfidence) ? "" : heard.text();
                ctx.calls().sayOnPhone(id, text, heard.millis(), heard.language());
            } catch (RuntimeException e) {
                log.warn("Turn failed on call {}: {}", id, e.getMessage());
            }
        });
    }

    // ---- The assistant's side (CallService.Sink) ----

    @Override
    public void speak(String text, String language) {
        int gen = generation.get();
        // Already on the call's worker when it comes from a turn; queued otherwise (a timer, a takeover).
        Runnable r = () -> {
            for (String part : VoiceClient.parts(text)) {
                if (generation.get() != gen || closing) {
                    return;
                }
                byte[] mulaw;
                try {
                    mulaw = ctx.speech(part, VoiceClient.languageOf(part, language));
                } catch (RuntimeException e) {
                    log.warn("Couldn't speak on call {}: {}", callId, e.getMessage());
                    return;
                }
                if (generation.get() != gen) {
                    return;
                }
                play(mulaw);
            }
        };
        if (Thread.currentThread() == worker) {
            r.run();
        } else {
            work.execute(r);
        }
    }

    private void play(byte[] mulaw) {
        if (ctx.settings().get().recording.enabled) {
            recorder.assistant(Audio.decode(mulaw));
        }
        for (int o = 0; o < mulaw.length; o += CHUNK) {
            byte[] chunk = java.util.Arrays.copyOfRange(mulaw, o, Math.min(mulaw.length, o + CHUNK));
            send(Map.of("event", "media", "streamSid", streamSid, "media", Map.of("payload", Base64.getEncoder().encodeToString(chunk))));
        }
        String name = "m" + marks.incrementAndGet();
        pending.add(name);
        send(Map.of("event", "mark", "streamSid", streamSid, "mark", Map.of("name", name)));
    }

    @Override
    public void dialDesk() {
        afterSpeech(() -> {
            AppSettings cfg = ctx.settings().get();
            String action = cfg.twilio.publicUrl + "/twilio/dial-done?call=" + callId;
            String twiml = "<Response><Dial timeout=\"" + cfg.phone.handoffWaitSeconds + "\" action=\"" + xml(action) + "\">"
                    + xml(cfg.twilio.transferNumber) + "</Dial></Response>";
            try {
                ctx.twilio().redirect(cfg.twilio, callSid, twiml);
            } catch (RuntimeException e) {
                log.error("Couldn't pass call {} to the desk phone: {}", callId, e.getMessage());
                ctx.calls().dialDone(callId, false, true);
            }
        });
    }

    @Override
    public void end() {
        afterSpeech(this::close);
    }

    /** Runs once everything queued has been heard (or after 20 seconds, in case a mark never comes back). */
    private void afterSpeech(Runnable r) {
        work.execute(() -> {
            if (pending.isEmpty()) {
                r.run();
                return;
            }
            whenQuiet = r;
            LATER.schedule(() -> {
                Runnable left = whenQuiet;
                if (left != null) {
                    whenQuiet = null;
                    left.run();
                }
            }, 20, TimeUnit.SECONDS);
        });
    }

    private boolean speaking() {
        return !pending.isEmpty();
    }

    private void close() {
        closing = true;
        try {
            // Twilio then runs the TwiML after <Connect>, which hangs up.
            ws.close(CloseStatus.NORMAL);
        } catch (IOException e) {
            log.debug("Close failed: {}", e.getMessage());
        }
    }

    private void saveRecording(String id) {
        AppSettings cfg = ctx.settings().get();
        if (!cfg.recording.enabled || recorder.seconds() < 1) {
            return;
        }
        String rel = LocalDate.now(ctx.zone()) + "/" + id + ".wav";
        try {
            recorder.write(ctx.recordingsDir().resolve(rel));
            ctx.calls().recorded(id, rel);
        } catch (RuntimeException e) {
            log.error("Couldn't save the recording of call {}", id, e);
        }
    }

    private void send(Map<String, Object> msg) {
        try {
            ws.sendMessage(new TextMessage(Json.write(new LinkedHashMap<>(msg))));
        } catch (IOException | IllegalStateException e) {
            log.debug("Send failed on call {}: {}", callId, e.getMessage());
        }
    }

    private static String xml(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
