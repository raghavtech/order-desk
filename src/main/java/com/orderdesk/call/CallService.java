package com.orderdesk.call;

import com.orderdesk.ai.OllamaClient;
import com.orderdesk.config.AppSettings;
import com.orderdesk.config.SettingsService;
import com.orderdesk.db.Audit;
import com.orderdesk.db.Ids;
import com.orderdesk.db.Locations;
import com.orderdesk.events.EventHub;
import com.orderdesk.menu.Menu;
import com.orderdesk.menu.MenuService;
import com.orderdesk.order.Cart;
import com.orderdesk.order.OrderService;
import com.orderdesk.order.Phones;
import com.orderdesk.order.QuoteService;
import com.orderdesk.staff.Staff;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.ContextRefreshedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Live phone calls. Each call is a {@link Dialogue} over the live shop; every turn is saved to the call record as it
 * happens, and every change is announced so the order board's live calls panel follows along. A call handed to a
 * person waits a set time for someone to take it; if nobody does, the caller is promised a callback, which goes on
 * the board.
 */
@Service
public class CallService {
    private static final Logger log = LoggerFactory.getLogger(CallService.class);

    /**
     * Where a call's audio goes. A phone call speaks the assistant's words down the line; the test line's browser
     * fetches them itself, so it has no sink.
     */
    public interface Sink {
        /** Speak this assistant turn, in the voice for its language. */
        void speak(String text, String language);

        /** Ring the desk phone, once the words before it have been heard. */
        void dialDesk();

        /** Hang up, once the last words have been heard. */
        void end();
    }

    /** One call in progress. Turns are handled one at a time, under {@code lock}. */
    static final class Live {
        final String id;
        final String locationId;
        final String channel;
        final String startedBy;
        final long startedAt;
        final Conversation c = new Conversation();
        final Object lock = new Object();
        Dialogue dialogue;
        int seq;
        boolean ended;
        Long handoffAt;
        ScheduledFuture<?> timer;
        String providerSid;
        Sink sink;
        boolean dialing;
        final List<CallView.Turn> turns = new ArrayList<>();

        Live(String id, String locationId, String channel, String startedBy) {
            this.id = id;
            this.locationId = locationId;
            this.channel = channel;
            this.startedBy = startedBy;
            this.startedAt = System.currentTimeMillis();
        }
    }

    private final CallRepository repo;
    private final MenuService menus;
    private final OrderService orders;
    private final QuoteService quotes;
    private final SettingsService settings;
    private final Locations locations;
    private final EventHub events;
    private final Audit audit;
    private final OrderAgent agent = new OrderAgent(new OllamaClient());
    private final TodayService today;
    private final Map<String, Live> live = new ConcurrentHashMap<>();
    private final Map<Menu, Lexicon> lexicons = java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());
    private final ScheduledExecutorService timers = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "call-timers");
        t.setDaemon(true);
        return t;
    });

    public CallService(CallRepository repo, MenuService menus, OrderService orders, QuoteService quotes, SettingsService settings,
                       Locations locations, EventHub events, Audit audit, TodayService today) {
        this.today = today;
        this.repo = repo;
        this.menus = menus;
        this.orders = orders;
        this.quotes = quotes;
        this.settings = settings;
        this.locations = locations;
        this.events = events;
        this.audit = audit;
    }

    /** Calls left open by a restart can't be resumed, and loading the model now saves the first caller the wait. */
    @EventListener(ContextRefreshedEvent.class)
    public void startUp() {
        int n = repo.closeOrphans(System.currentTimeMillis());
        if (n > 0) {
            log.info("Closed {} call(s) left open by the last shutdown", n);
        }
        locations.primary().ifPresent(l -> {
            AppSettings.Ollama o = settings.get(l.id()).ollama;
            Thread t = new Thread(() -> new OllamaClient().warm(o, o.chatModel), "warm-model");
            t.setDaemon(true);
            t.start();
        });
    }

    /** Starts a call on the browser test line, as if from {@code callerPhone} (which may be blank: no caller ID). */
    public CallView start(Staff s, String callerPhone, String channel) {
        if (!settings.get(s.locationId()).phone.assistant) {
            throw new IllegalArgumentException("The phone assistant is turned off in Settings.");
        }
        return start(s.locationId(), s.id(), callerPhone, channel, null, null);
    }

    /**
     * What callers hear now, for the assistant page: the greeting (the language menu when there's more than one
     * language), the welcome and goodbye in each language, and the closed message.
     */
    public Map<String, Object> preview(String locationId) {
        AppSettings cfg = settings.get(locationId);
        List<String> languages = Phrases.SUPPORTED.stream().filter(cfg.languages.enabled::contains).toList();
        Menu menu = menus.get(locationId);
        Dialogue d = new Dialogue(new LiveShop(locationId, "preview", lexicons.computeIfAbsent(menu, Lexicon::new), settings, orders, quotes,
                agent, today), new Phrases());
        Conversation c = new Conversation();
        c.languages = languages.isEmpty() ? List.of("en") : languages;
        c.language = c.languages.contains(cfg.languages.greeting) ? cfg.languages.greeting : c.languages.get(0);
        if (c.languages.size() > 1) {
            c.stage = Conversation.Stage.LANGUAGE;
        }
        Map<String, Object> out = new java.util.LinkedHashMap<>();
        out.put("greeting", d.openGreeting(c));
        out.put("greetingLanguage", c.language);
        Map<String, Map<String, String>> per = new java.util.LinkedHashMap<>();
        for (String l : c.languages) {
            per.put(l, Map.of("welcome", d.welcomeIn(l), "goodbye", d.goodbyeIn(l)));
        }
        out.put("languages", per);
        Conversation closed = new Conversation();
        closed.languages = c.languages;
        closed.language = c.language;
        out.put("closed", d.closedMessage(closed));
        com.orderdesk.config.OpeningHours hours = new com.orderdesk.config.OpeningHours(cfg.hours, settings.zone(locationId));
        out.put("hoursOn", cfg.hours.enabled);
        out.put("openNow", hours.openAt(System.currentTimeMillis()));
        return out;
    }

    /** A call on the phone line: Twilio's call id, and the sink that speaks into it. */
    public CallView startPhone(String locationId, String callerPhone, String callSid, Sink sink) {
        return start(locationId, null, callerPhone, "PHONE", callSid, sink);
    }

    private CallView start(String locationId, String staffId, String callerPhone, String channel, String providerSid, Sink sink) {
        AppSettings cfg = settings.get(locationId);
        Live l = new Live(Ids.next("cal"), locationId, channel, staffId);
        String phone;
        try {
            phone = Phones.normalize(callerPhone, cfg.business.callingCode);
        } catch (IllegalArgumentException e) {
            // Withheld numbers arrive as "anonymous" or similar.
            phone = null;
        }
        l.c.callerPhone = phone;
        // With more than one language on, the call starts with the language menu, and keeps the language chosen.
        l.c.languages = Phrases.SUPPORTED.stream().filter(cfg.languages.enabled::contains).toList();
        if (l.c.languages.isEmpty()) {
            l.c.languages = List.of("en");
        }
        l.c.language = l.c.languages.contains(cfg.languages.greeting) ? cfg.languages.greeting : l.c.languages.get(0);
        if (l.c.languages.size() > 1) {
            l.c.stage = Conversation.Stage.LANGUAGE;
        }
        l.providerSid = providerSid;
        l.sink = sink;
        l.dialogue = dialogue(l);
        repo.create(locationId, l.id, channel, l.c.callerPhone, l.c.language, l.startedAt, staffId);
        if (providerSid != null) {
            repo.providerSid(l.id, providerSid);
        }
        live.put(l.id, l);
        synchronized (l.lock) {
            String hello = l.dialogue.greet(l.c);
            record(l, "AI", hello, null, List.of(), null);
            if (l.c.stage == Conversation.Stage.ENDED) {
                // Outside opening hours: the closed message, then the call ends.
                record(l, "SYSTEM", "Closed: outside opening hours.", null, List.of(), null);
                end(l, "CLOSED");
            }
        }
        announce(l, "started");
        return view(l);
    }

    /** How many phone calls are in progress, for the line's limit. */
    public long livePhoneCalls(String locationId) {
        return live.values().stream().filter(l -> l.locationId.equals(locationId) && !l.ended && "PHONE".equals(l.channel)).count();
    }

    private Dialogue dialogue(Live l) {
        Menu menu = menus.get(l.locationId);
        Lexicon lex = lexicons.computeIfAbsent(menu, Lexicon::new);
        return new Dialogue(new LiveShop(l.locationId, l.id, lex, settings, orders, quotes, agent, today), new Phrases());
    }

    /** What the caller said (typed on the test line, or transcribed from speech). */
    public CallView say(Staff s, String id, String text, Long sttMillis) {
        return say(find(s, id), text, sttMillis, null);
    }

    /** @param language the language speech recognition heard, or null to go by the script of the words */
    public CallView say(Staff s, String id, String text, Long sttMillis, String language) {
        return say(find(s, id), text, sttMillis, language);
    }

    /** The language a call on the phone line is in now; null if it has ended. */
    public String language(String callId) {
        Live l = live.get(callId);
        return l == null ? null : l.c.language;
    }

    /**
     * The languages speech recognition should listen for: all those on offer while the caller is choosing, then only
     * the one chosen, so recognition never drifts into another language mid-call.
     */
    public List<String> hearing(String callId) {
        Live l = live.get(callId);
        if (l == null) {
            return List.of("en");
        }
        return l.c.stage == Conversation.Stage.LANGUAGE ? l.c.languages : List.of(l.c.language);
    }

    public List<String> hearing(Staff s, String id) {
        return hearing(find(s, id).id);
    }

    /** What a caller on the phone line said. */
    public CallView sayOnPhone(String callId, String text, Long sttMillis) {
        return sayOnPhone(callId, text, sttMillis, null);
    }

    public CallView sayOnPhone(String callId, String text, Long sttMillis, String language) {
        Live l = live.get(callId);
        if (l == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "That call has ended.");
        }
        return say(l, text, sttMillis, language);
    }

    private CallView say(Live l, String text, Long sttMillis, String language) {
        synchronized (l.lock) {
            if (l.ended) {
                return view(l);
            }
            // While the language is being chosen, what speech recognition heard helps a caller who goes straight into
            // an order. After that the call keeps its language.
            boolean choosing = l.c.stage == Conversation.Stage.LANGUAGE;
            l.c.heardLanguage = choosing ? language : null;
            String before = l.c.language;
            // The menu may have changed since the call began (an item 86'd); the conversation keeps its cart.
            l.dialogue = dialogue(l);
            long started = System.currentTimeMillis();
            record(l, "CALLER", text, null, List.of(), sttMillis);
            Dialogue.Reply r = l.dialogue.handle(l.c, text);
            long took = System.currentTimeMillis() - started;
            if (choosing && l.c.stage != Conversation.Stage.LANGUAGE) {
                record(l, "SYSTEM", "Language: " + com.orderdesk.config.Language.NAMES.getOrDefault(l.c.language, l.c.language) + ".",
                        null, List.of(), null);
                if (!l.c.language.equals(before)) {
                    repo.language(l.id, l.c.language);
                }
            }
            if (!r.text().isEmpty()) {
                record(l, "AI", r.text(), r.path(), r.trace(), took);
            }
            switch (r.effect()) {
                case PLACED -> {
                    repo.update(l.id, l.c, "ORDER", null, null);
                    audit.log(l.locationId, null, "call.order", l.id, "#" + l.c.orderNumber);
                }
                case HANDOFF -> handoff(l);
                case END -> end(l, l.c.orderId != null ? "ORDER" : "NO_ORDER");
                default -> repo.update(l.id, l.c, null, null, null);
            }
        }
        announce(l, "turn");
        return view(l);
    }

    /** Speech too unclear to act on: the caller is asked to repeat, and two in a row go to a person. */
    public CallView notCaught(Staff s, String id) {
        return say(s, id, "", null);
    }

    private void handoff(Live l) {
        l.handoffAt = System.currentTimeMillis();
        repo.update(l.id, l.c, null, null, null);
        AppSettings cfg = settings.get(l.locationId);
        if (l.sink != null && !cfg.twilio.transferNumber.isBlank()) {
            // A phone call rings the desk phone; Twilio reports whether anyone answered (see dialDone).
            l.dialing = true;
            l.sink.dialDesk();
        } else {
            l.timer = timers.schedule(() -> noPickup(l), cfg.phone.handoffWaitSeconds, TimeUnit.SECONDS);
        }
        events.publish(l.locationId, "call", Map.of("id", l.id, "action", "handoff", "reason", String.valueOf(l.c.handoffReason)));
    }

    /** Nobody took the call in time: promise a callback and put it on the board. */
    void noPickup(Live l) {
        synchronized (l.lock) {
            if (l.ended) {
                return;
            }
            String phone = l.c.phone != null ? l.c.phone : l.c.callerPhone;
            String words = new Phrases().callback(Spoken.lastFour(phone));
            record(l, "AI", words, "rules", List.of("no one took the call"), null);
            repo.callback(l.locationId, l.id, phone, l.c.name, l.c.handoffReason == null ? "Asked for a person" : l.c.handoffReason);
            end(l, "CALLBACK");
        }
        events.publish(l.locationId, "callback", Map.of("callId", l.id));
        announce(l, "callback");
    }

    /**
     * A person takes the call. On a phone line they're connected to the caller; on the test line the assistant
     * stops. Either way the cart so far is handed over for order entry.
     */
    public CallView takeOver(Staff s, String id) {
        Live l = find(s, id);
        synchronized (l.lock) {
            if (l.ended) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "That call has ended.");
            }
            if (l.timer != null) {
                l.timer.cancel(false);
            }
            if (l.sink != null && !l.dialing) {
                if (settings.get(l.locationId).twilio.transferNumber.isBlank()) {
                    throw new IllegalArgumentException("Set the desk phone number in Settings, so a call can be passed to it.");
                }
                l.dialing = true;
                record(l, "AI", Phrases.of(l.c.language).takenOver(), "rules", List.of(s.name() + " took the call"), null);
                l.sink.dialDesk();
            } else if (l.sink == null) {
                record(l, "AI", Phrases.of(l.c.language).takenOver(), "rules", List.of(s.name() + " took the call"), null);
            } else {
                record(l, "SYSTEM", s.name() + " picked up.", null, List.of(), null);
            }
            l.ended = true;
            l.c.stage = Conversation.Stage.ENDED;
            repo.update(l.id, l.c, l.c.orderId != null ? "ORDER" : "TAKEN_OVER", System.currentTimeMillis(), s.id());
            audit.log(l.locationId, s.id(), "call.take-over", l.id, null);
        }
        announce(l, "taken");
        timers.schedule(() -> live.remove(l.id), 60, TimeUnit.SECONDS);
        return view(l);
    }

    public CallView hangUp(Staff s, String id) {
        Live l = find(s, id);
        synchronized (l.lock) {
            if (!l.ended) {
                record(l, "SYSTEM", "The caller hung up.", null, List.of(), null);
                end(l, l.c.orderId != null ? "ORDER" : "ABANDONED");
            }
        }
        announce(l, "ended");
        return view(l);
    }

    /**
     * Twilio's report on ringing the desk phone: answered, or not. Returns the TwiML for what happens next: nothing
     * if someone talked to the caller, otherwise a callback promise and goodbye.
     */
    public String dialDone(String callId, boolean answered) {
        return dialDone(callId, answered, false);
    }

    /**
     * @param streamLive true when ringing the desk phone failed before the call left the audio stream, so the
     *                   assistant says the callback promise itself and then hangs up
     */
    public String dialDone(String callId, boolean answered, boolean streamLive) {
        Live l = live.get(callId);
        if (l == null) {
            return "<Response><Hangup/></Response>";
        }
        String words;
        synchronized (l.lock) {
            if (answered) {
                record(l, "SYSTEM", "Answered on the desk phone.", null, List.of(), null);
                if (!l.ended) {
                    l.ended = true;
                    l.c.stage = Conversation.Stage.ENDED;
                    repo.update(l.id, l.c, l.c.orderId != null ? "ORDER" : "TAKEN_OVER", System.currentTimeMillis(), null);
                }
                announce(l, "taken");
                return "<Response><Hangup/></Response>";
            }
            String phone = l.c.phone != null ? l.c.phone : l.c.callerPhone;
            words = new Phrases().callback(Spoken.lastFour(phone));
            if (!streamLive) {
                // The stream ended when the desk phone was dialled; Twilio says these words instead (below).
                l.sink = null;
            }
            record(l, "AI", words, "rules", List.of(streamLive ? "couldn't ring the desk phone" : "no one answered the desk phone"), null);
            repo.callback(l.locationId, l.id, phone, l.c.name, l.c.handoffReason == null ? "Asked for a person" : l.c.handoffReason);
            end(l, "CALLBACK");
        }
        events.publish(l.locationId, "callback", Map.of("callId", l.id));
        announce(l, "callback");
        // Twilio's own voice says it: the audio stream ended when the desk phone was dialled.
        return "<Response><Say voice=\"alice\">" + xml(words) + "</Say><Hangup/></Response>";
    }

    static String xml(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    /** The caller hung up, or the line dropped. */
    public void phoneHungUp(String callId) {
        Live l = live.get(callId);
        if (l == null) {
            return;
        }
        synchronized (l.lock) {
            if (!l.ended && !l.dialing) {
                record(l, "SYSTEM", "The caller hung up.", null, List.of(), null);
                l.sink = null;
                end(l, l.c.orderId != null ? "ORDER" : "ABANDONED");
            }
        }
        announce(l, "ended");
    }

    public void recorded(String callId, String path) {
        repo.recording(callId, path);
    }

    private void end(Live l, String outcome) {
        l.ended = true;
        if (l.timer != null) {
            l.timer.cancel(false);
        }
        if (l.sink != null) {
            l.sink.end();
        }
        l.c.stage = Conversation.Stage.ENDED;
        repo.update(l.id, l.c, outcome, System.currentTimeMillis(), null);
        // Kept briefly so the test line can show the last turn, then dropped.
        timers.schedule(() -> live.remove(l.id), 60, TimeUnit.SECONDS);
    }

    private void record(Live l, String speaker, String text, String path, List<String> trace, Long millis) {
        int seq = l.seq++;
        repo.turn(l.id, seq, speaker, text, path, trace, millis);
        l.turns.add(new CallView.Turn(seq, System.currentTimeMillis(), speaker, text, path, trace, millis));
        if (l.sink != null && speaker.equals("AI")) {
            l.sink.speak(text, l.c.language);
        }
    }

    private void announce(Live l, String action) {
        events.publish(l.locationId, "call", Map.of("id", l.id, "action", action, "stage", l.c.stage.name()));
    }

    Live find(Staff s, String id) {
        Live l = live.get(id);
        if (l == null || !l.locationId.equals(s.locationId())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "That call has ended.");
        }
        return l;
    }

    public CallView get(Staff s, String id) {
        return view(find(s, id));
    }

    /** Calls in progress, for the live calls panel: handed-off calls first, then the newest. */
    public List<CallView> live(Staff s) {
        return live.values().stream().filter(l -> l.locationId.equals(s.locationId()) && !l.ended).map(this::view)
                .sorted(Comparator.comparing((CallView v) -> v.handoffAt() == null).thenComparing(CallView::startedAt, Comparator.reverseOrder()))
                .toList();
    }

    /** The call's cart as a draft order, for whoever took the call over. */
    public OrderService.Draft draft(Staff s, String id) {
        CallRepository.Record r = repo.get(s.locationId(), id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No such call."));
        List<Cart.Line> cart = com.orderdesk.db.Json.read(r.cart(), new tools.jackson.core.type.TypeReference<List<Cart.Line>>() {});
        Live l = live.get(id);
        String allergy = l != null ? l.c.allergyNote : "";
        return new OrderService.Draft(cart, r.customerName() == null ? "" : r.customerName(), r.callerPhone() == null ? "" : r.callerPhone(),
                allergy, "", null, com.orderdesk.order.Order.Channel.STAFF_PHONE);
    }

    CallView view(Live l) {
        Conversation c = l.c;
        Lexicon lex = lexicons.computeIfAbsent(menus.get(l.locationId), Lexicon::new);
        List<String> lines = new ArrayList<>();
        for (Cart.Line line : c.cart) {
            lines.add(l.dialogue.describe(line));
        }
        long total = c.cart.isEmpty() ? 0 : new LiveShop(l.locationId, l.id, lex, settings, orders, quotes, agent, today).price(c.cart, c.allergyNote, c.requestedAt).totalCents();
        return new CallView(l.id, l.channel, c.callerPhone, c.language, l.startedAt, c.stage.name(), l.ended, c.handoffReason, l.handoffAt,
                c.name, lines, total, c.orderId, c.orderNumber, List.copyOf(l.turns));
    }

    /** Deletes transcripts and recordings past their retention periods, every night at 3 am. */
    @Scheduled(cron = "0 0 3 * * *")
    public void purge() {
        locations.primary().ifPresent(loc -> {
            AppSettings cfg = settings.get(loc.id());
            int n = repo.purgeTurns(loc.id(), System.currentTimeMillis() - cfg.transcripts.retentionDays * 86_400_000L);
            if (n > 0) {
                log.info("Deleted {} transcript turns older than {} days", n, cfg.transcripts.retentionDays);
            }
            purgeRecordings(loc.id(), System.currentTimeMillis() - cfg.recording.audioRetentionDays * 86_400_000L);
        });
    }

    /** Deletes recordings of calls before the cutoff, and their empty day folders. */
    public int purgeRecordings(String locationId, long before) {
        java.nio.file.Path base = settings.recordingsDir(locationId).toAbsolutePath().normalize();
        int deleted = 0;
        for (CallRepository.Recording r : repo.recordingsBefore(locationId, before)) {
            java.nio.file.Path file = base.resolve(r.recording()).normalize();
            try {
                if (file.startsWith(base)) {
                    java.nio.file.Files.deleteIfExists(file);
                    java.nio.file.Path dir = file.getParent();
                    try (var left = java.nio.file.Files.list(dir)) {
                        if (left.findAny().isEmpty()) {
                            java.nio.file.Files.delete(dir);
                        }
                    }
                }
                repo.recording(r.id(), null);
                deleted++;
            } catch (java.io.IOException e) {
                log.warn("Couldn't delete recording {}: {}", file, e.getMessage());
            }
        }
        if (deleted > 0) {
            log.info("Deleted {} call recordings past the retention period", deleted);
        }
        return deleted;
    }
}
