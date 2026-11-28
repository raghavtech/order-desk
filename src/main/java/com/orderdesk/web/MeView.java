package com.orderdesk.web;

import com.orderdesk.config.SettingsService;
import com.orderdesk.staff.Role;
import com.orderdesk.staff.Staff;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/** What the web app needs to know about the signed-in person and their shop. */
@Component
public class MeView {
    private final SettingsService settings;

    public MeView(SettingsService settings) {
        this.settings = settings;
    }

    public Map<String, Object> of(Staff s) {
        var cfg = settings.get(s.locationId());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("staff", s);
        out.put("shop", cfg.business.name);
        out.put("owner", s.role() == Role.OWNER);
        out.put("canPlayRecordings", cfg.recording.playbackRoles.contains(s.role()));
        out.put("currency", cfg.business.currency);
        out.put("uncollectedAfterMinutes", cfg.kitchen.uncollectedAfterMinutes);
        return out;
    }
}
