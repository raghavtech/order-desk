package com.orderdesk.web;

import com.orderdesk.auth.CurrentUser;
import com.orderdesk.call.CallService;
import com.orderdesk.call.Today;
import com.orderdesk.call.TodayService;
import com.orderdesk.call.VoiceClient;
import com.orderdesk.config.SettingsService;
import com.orderdesk.staff.Staff;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * The phone assistant page: today's announcement and specials (owner and receptionists), and a preview of what callers
 * hear, as text and as speech. The persona, hours and languages are part of the settings (owner only).
 */
@RestController
@RequestMapping("/api/assistant")
public class AssistantController {
    private final TodayService today;
    private final CallService calls;
    private final VoiceClient voice;
    private final SettingsService settings;

    public AssistantController(TodayService today, CallService calls, VoiceClient voice, SettingsService settings) {
        this.today = today;
        this.calls = calls;
        this.voice = voice;
        this.settings = settings;
    }

    public record TodayInput(Map<String, String> announcement, String announceUntil, List<String> specials) {}

    @GetMapping("/today")
    public Map<String, Object> today() {
        String loc = CurrentUser.get().locationId();
        return Map.of("today", today.current(loc), "date", today.date(loc));
    }

    @PutMapping("/today")
    public Map<String, Object> saveToday(@RequestBody TodayInput in) {
        Staff s = CurrentUser.get();
        Today t = today.save(s.locationId(), s.id(), in.announcement(), in.announceUntil(), in.specials());
        return Map.of("today", t, "date", today.date(s.locationId()));
    }

    /** What callers hear now, built from the saved settings and today's announcement and specials. */
    @GetMapping("/preview")
    public Map<String, Object> preview() {
        return calls.preview(CurrentUser.get().locationId());
    }

    /** Text split as a call would speak it: each sentence with the language whose voice says it. */
    @GetMapping("/parts")
    public List<Map<String, String>> parts(@RequestParam String text, @RequestParam(defaultValue = "en") String language) {
        return VoiceClient.parts(cap(text)).stream().map(p -> Map.of("text", p, "language", VoiceClient.languageOf(p, language))).toList();
    }

    /** One sentence spoken in a language's voice, as the assistant would say it. */
    @GetMapping("/hear")
    public ResponseEntity<byte[]> hear(@RequestParam String text, @RequestParam(defaultValue = "en") String language) {
        var phone = settings.get(CurrentUser.get().locationId()).phone;
        byte[] wav = voice.speak(phone, cap(text), VoiceClient.languageOf(text, language));
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("audio/wav")).header("Cache-Control", "private, no-store").body(wav);
    }

    private static String cap(String text) {
        if (text.length() > 600) {
            throw new IllegalArgumentException("That's too long to say in one go.");
        }
        return text;
    }
}
