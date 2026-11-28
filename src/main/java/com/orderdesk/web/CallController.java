package com.orderdesk.web;

import com.orderdesk.auth.CurrentUser;
import com.orderdesk.call.CallRepository;
import com.orderdesk.call.CallService;
import com.orderdesk.call.CallView;
import com.orderdesk.call.VoiceClient;
import com.orderdesk.config.SettingsService;
import com.orderdesk.menu.Menu;
import com.orderdesk.menu.MenuService;
import com.orderdesk.order.OrderService;
import com.orderdesk.staff.Staff;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Phone calls: the browser test line, the live calls panel, taking a call over, call records and callbacks.
 * Audio from the test line is transcribed locally and handled like typed words.
 */
@RestController
public class CallController {
    private final CallService calls;
    private final CallRepository records;
    private final VoiceClient voice;
    private final SettingsService settings;
    private final MenuService menus;
    private final com.orderdesk.db.Audit audit;

    public CallController(CallService calls, CallRepository records, VoiceClient voice, SettingsService settings, MenuService menus,
                          com.orderdesk.db.Audit audit) {
        this.audit = audit;
        this.calls = calls;
        this.records = records;
        this.voice = voice;
        this.settings = settings;
        this.menus = menus;
    }

    /** Whether calls can be spoken: the local voice service answers. */
    @GetMapping("/api/calls/voice")
    public Map<String, Boolean> voice() {
        return Map.of("available", voice.available(settings.get(CurrentUser.get().locationId()).phone));
    }

    public record Start(String callerPhone) {}

    @PostMapping("/api/calls")
    public CallView start(@RequestBody(required = false) Start req) {
        return calls.start(CurrentUser.get(), req == null ? null : req.callerPhone(), "TEST_LINE");
    }

    @GetMapping("/api/calls/live")
    public List<CallView> live() {
        return calls.live(CurrentUser.get());
    }

    @GetMapping("/api/calls/{id}")
    public CallView get(@PathVariable String id) {
        return calls.get(CurrentUser.get(), id);
    }

    public record Say(String text) {}

    @PostMapping("/api/calls/{id}/say")
    public CallView say(@PathVariable String id, @RequestBody Say req) {
        String text = req.text() == null ? "" : req.text().trim();
        if (text.length() > 1000) {
            throw new IllegalArgumentException("That's too long for one turn.");
        }
        return calls.say(CurrentUser.get(), id, text, null);
    }

    public record Heard(String heard, long millis, CallView call) {}

    /** What the caller said, as recorded audio. Transcribed on this machine, then handled like typed words. */
    @PostMapping("/api/calls/{id}/audio")
    public Heard audio(@PathVariable String id, @RequestBody byte[] audio,
                       @RequestHeader(value = "Content-Type", required = false) String type) {
        Staff s = CurrentUser.get();
        CallView c = calls.get(s, id);
        if (audio.length == 0 || audio.length > 5 * 1024 * 1024) {
            throw new IllegalArgumentException("No audio, or more than 5 MB.");
        }
        var cfg = settings.get(s.locationId()).phone;
        var heard = voice.transcribe(cfg, audio, type, c.language(), calls.hearing(s, id), vocabulary(s.locationId()));
        if (heard.text().isBlank() || heard.text().matches("(?i)[\\s.,!?]*(thanks for watching|thank you for watching)?[\\s.,!?]*")) {
            // Silence or noise: say nothing back, or the assistant would talk over room noise.
            return new Heard("", heard.millis(), c);
        }
        if (heard.unclear(cfg.minConfidence)) {
            return new Heard("", heard.millis(), calls.notCaught(s, id));
        }
        return new Heard(heard.text(), heard.millis(), calls.say(s, id, heard.text(), heard.millis(), heard.language()));
    }

    /** The menu's names, as words speech recognition should expect. */
    private String vocabulary(String locationId) {
        Menu m = menus.get(locationId);
        String names = m.items().stream().map(Menu.Item::name).collect(Collectors.joining(", "));
        String choices = m.groups().stream().flatMap(g -> g.modifiers().stream()).map(Menu.Modifier::name).distinct().collect(Collectors.joining(", "));
        String v = "Takeaway phone order. " + names + ". " + choices + ".";
        return v.length() > 800 ? v.substring(0, 800) : v;
    }

    /** How many parts (roughly sentences) an assistant turn is spoken in. */
    @GetMapping("/api/calls/{id}/turns/{seq}/parts")
    public Map<String, Integer> parts(@PathVariable String id, @PathVariable int seq) {
        return Map.of("parts", VoiceClient.parts(aiTurn(id, seq)).size());
    }

    @GetMapping("/api/calls/{id}/turns/{seq}/speech")
    public ResponseEntity<byte[]> speech(@PathVariable String id, @PathVariable int seq, @RequestParam(required = false) Integer part) {
        String text = aiTurn(id, seq);
        if (part != null) {
            List<String> parts = VoiceClient.parts(text);
            if (part < 0 || part >= parts.size()) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No such part.");
            }
            text = parts.get(part);
        }
        byte[] wav = voice.speak(settings.get(CurrentUser.get().locationId()).phone, text,
                VoiceClient.languageOf(text, calls.get(CurrentUser.get(), id).language()));
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("audio/wav")).header("Cache-Control", "private, no-store").body(wav);
    }

    private String aiTurn(String id, int seq) {
        CallView c = calls.get(CurrentUser.get(), id);
        return c.turns().stream().filter(t -> t.seq() == seq && t.speaker().equals("AI")).findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No such turn.")).text();
    }

    @PostMapping("/api/calls/{id}/take-over")
    public Map<String, Object> takeOver(@PathVariable String id) {
        Staff s = CurrentUser.get();
        CallView v = calls.takeOver(s, id);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("call", v);
        out.put("draft", calls.draft(s, id));
        return out;
    }

    @GetMapping("/api/calls/{id}/draft")
    public OrderService.Draft draft(@PathVariable String id) {
        return calls.draft(CurrentUser.get(), id);
    }

    @PostMapping("/api/calls/{id}/hang-up")
    public CallView hangUp(@PathVariable String id) {
        return calls.hangUp(CurrentUser.get(), id);
    }

    // Call records: owner only, since they hold what callers said.

    @GetMapping("/api/call-records")
    public List<CallRepository.Record> records(@RequestParam(defaultValue = "100") int limit) {
        return records.recent(CurrentUser.get().locationId(), Math.max(1, Math.min(limit, 500)));
    }

    @GetMapping("/api/call-records/{id}")
    public Map<String, Object> record(@PathVariable String id) {
        Staff s = CurrentUser.get();
        var r = records.get(s.locationId(), id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No such call."));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("record", r);
        out.put("turns", records.turns(id));
        return out;
    }

    /**
     * A call's recording, for the roles allowed in Settings (the owner always). Served through the app, never as a
     * file link, and every playback goes in the audit log.
     */
    @GetMapping("/api/call-records/{id}/recording")
    public ResponseEntity<org.springframework.core.io.Resource> recording(@PathVariable String id) {
        Staff s = CurrentUser.get();
        var cfg = settings.get(s.locationId());
        if (!cfg.recording.playbackRoles.contains(s.role())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Your role can't play call recordings.");
        }
        var r = records.get(s.locationId(), id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No such call."));
        if (r.recording() == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "This call has no recording, or it has been deleted.");
        }
        java.nio.file.Path base = settings.recordingsDir(s.locationId()).toAbsolutePath().normalize();
        java.nio.file.Path file = base.resolve(r.recording()).normalize();
        if (!file.startsWith(base) || !java.nio.file.Files.isRegularFile(file)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "The recording file is missing.");
        }
        audit.log(s.locationId(), s.id(), "recording.play", id, r.callerPhone());
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("audio/wav")).header("Cache-Control", "private, no-store")
                .body(new org.springframework.core.io.FileSystemResource(file));
    }

    // Callbacks owed to callers nobody could take.

    @GetMapping("/api/callbacks")
    public List<CallRepository.Callback> callbacks() {
        return records.openCallbacks(CurrentUser.get().locationId());
    }

    @PostMapping("/api/callbacks/{id}/done")
    public Map<String, Boolean> callbackDone(@PathVariable String id) {
        Staff s = CurrentUser.get();
        if (records.doneCallback(s.locationId(), id, s.id()) == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "That callback is already done.");
        }
        return Map.of("ok", true);
    }
}
