package com.orderdesk.web;

import com.orderdesk.auth.CurrentUser;
import com.orderdesk.config.AppSettings;
import com.orderdesk.config.Language;
import com.orderdesk.config.SettingsService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/** The shop's settings. Owner only. */
@RestController
@RequestMapping("/api/settings")
public class SettingsController {
    private final SettingsService settings;

    public SettingsController(SettingsService settings) {
        this.settings = settings;
    }

    @GetMapping
    public AppSettings get() {
        return SettingsService.masked(settings.get(CurrentUser.get().locationId()));
    }

    @GetMapping("/defaults")
    public AppSettings defaults() {
        AppSettings d = new AppSettings();
        d.business.name = get().business.name;
        return d;
    }

    /** Facts the settings page shows next to the fields: the languages offered and the real recordings folder. */
    @GetMapping("/info")
    public Map<String, Object> info() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("languages", Language.NAMES);
        out.put("recordingsDir", settings.recordingsDir(CurrentUser.get().locationId()).toString());
        out.put("dataDir", settings.dataDir().toString());
        String pub = settings.get(CurrentUser.get().locationId()).twilio.publicUrl;
        out.put("twilioVoiceUrl", pub.isBlank() ? null : pub + "/twilio/voice");
        out.put("twilioSmsUrl", pub.isBlank() ? null : pub + "/twilio/sms");
        return out;
    }

    @PutMapping
    public AppSettings update(@Valid @RequestBody AppSettings next) {
        settings.keepSecrets(CurrentUser.get().locationId(), next);
        return SettingsService.masked(settings.update(CurrentUser.get(), next));
    }
}
