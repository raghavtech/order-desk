package com.orderdesk.config;

import com.orderdesk.db.Audit;
import com.orderdesk.db.Locations;
import com.orderdesk.staff.Role;
import com.orderdesk.staff.Staff;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Path;
import java.time.DateTimeException;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Currency;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Each location's settings, stored as one JSON document in the database and cached in memory. */
@Service
public class SettingsService {
    private static final JsonMapper JSON = JsonMapper.builder()
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();

    private final JdbcClient db;
    private final Locations locations;
    private final Audit audit;
    private final Path dataDir;
    private final Map<String, AppSettings> cache = new ConcurrentHashMap<>();

    public SettingsService(JdbcClient db, Locations locations, Audit audit, @Value("${orderdesk.data-dir}") String dataDir) {
        this.db = db;
        this.locations = locations;
        this.audit = audit;
        this.dataDir = Path.of(dataDir).toAbsolutePath();
    }

    public Path dataDir() {
        return dataDir;
    }

    public AppSettings get(String locationId) {
        return cache.computeIfAbsent(locationId, id -> db.sql("SELECT json FROM setting WHERE location_id = ?")
                .param(id).query(String.class).optional()
                .map(json -> JSON.readValue(json, AppSettings.class))
                .orElseGet(AppSettings::new));
    }

    /** The shop's time zone: the one in settings, or the server's. */
    public java.time.ZoneId zone(String locationId) {
        String tz = get(locationId).business.timeZone;
        return tz.isBlank() ? java.time.ZoneId.systemDefault() : java.time.ZoneId.of(tz);
    }

    /** Where this location's call audio is written. */
    public Path recordingsDir(String locationId) {
        String dir = get(locationId).recording.storageDir;
        return dir.isBlank() ? dataDir.resolve("recordings") : Path.of(dir);
    }

    @Transactional
    public AppSettings update(Staff actor, AppSettings next) {
        validate(next);
        normalize(next);
        // Compared masked, so the audit log never holds the auth token.
        List<String> changed = changes(masked(get(actor.locationId())), masked(next));
        save(actor.locationId(), next, actor.id());
        locations.rename(actor.locationId(), next.business.name);
        if (!changed.isEmpty()) {
            audit.log(actor.locationId(), actor.id(), "settings.update", null, String.join("; ", changed));
        }
        return next;
    }

    /** Each changed setting as "path: old → new", for the audit log. */
    static List<String> changes(AppSettings before, AppSettings after) {
        List<String> out = new ArrayList<>();
        diff("", JSON.valueToTree(before), JSON.valueToTree(after), out);
        return out;
    }

    private static void diff(String path, JsonNode a, JsonNode b, List<String> out) {
        if (a != null && b != null && a.isObject() && b.isObject()) {
            for (String name : b.propertyNames()) {
                diff(path.isEmpty() ? name : path + "." + name, a.get(name), b.get(name), out);
            }
        } else if (a == null || !a.equals(b)) {
            out.add(path + ": " + (a == null ? "(none)" : a.toString()) + " → " + b);
        }
    }

    /** Writes settings without an actor, for first-run setup. */
    public void save(String locationId, AppSettings s, String by) {
        String json = JSON.writeValueAsString(s);
        long now = System.currentTimeMillis();
        int n = db.sql("UPDATE setting SET json = ?, updated_at = ?, updated_by = ? WHERE location_id = ?")
                .params(json, now, by, locationId).update();
        if (n == 0) {
            db.sql("INSERT INTO setting (location_id, json, updated_at, updated_by) VALUES (?, ?, ?, ?)")
                    .params(locationId, json, now, by).update();
        }
        cache.put(locationId, JSON.readValue(json, AppSettings.class));
    }

    static void validate(AppSettings s) {
        if (s.business.name.isBlank()) {
            throw new IllegalArgumentException("The shop needs a name.");
        }
        if (!s.business.timeZone.isBlank()) {
            try {
                ZoneId.of(s.business.timeZone.trim());
            } catch (DateTimeException e) {
                throw new IllegalArgumentException("\"" + s.business.timeZone + "\" isn't a time zone. Use a name like America/Chicago.");
            }
        }
        try {
            Currency.getInstance(s.business.currency.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("\"" + s.business.currency + "\" isn't a currency code. Use one like USD or INR.");
        }
        if (!s.business.callingCode.trim().matches("\\d{1,4}")) {
            throw new IllegalArgumentException("The calling code is 1 to 4 digits, such as 1 or 91.");
        }
        if (s.languages.enabled.isEmpty()) {
            throw new IllegalArgumentException("Turn on at least one language.");
        }
        for (String code : s.languages.enabled) {
            if (!Language.NAMES.containsKey(code)) {
                throw new IllegalArgumentException("\"" + code + "\" isn't a supported language. Supported: " + String.join(", ", Language.CODES) + ".");
            }
        }
        OpeningHours.validate(s.hours);
        for (var texts : List.of(s.assistant.greeting, s.assistant.goodbye, s.assistant.closed)) {
            for (var e : texts.entrySet()) {
                if (!Language.NAMES.containsKey(e.getKey())) {
                    throw new IllegalArgumentException("\"" + e.getKey() + "\" isn't a language code.");
                }
                if (e.getValue() != null && e.getValue().length() > 300) {
                    throw new IllegalArgumentException("Keep the assistant's messages under 300 characters; they're read aloud.");
                }
            }
        }
        if (!s.languages.enabled.contains(s.languages.greeting)) {
            throw new IllegalArgumentException("The greeting language must be one of the languages that are turned on.");
        }
        if (!s.recording.playbackRoles.contains(Role.OWNER)) {
            throw new IllegalArgumentException("The owner can always play recordings back.");
        }
        String dir = expandHome(s.recording.storageDir.trim());
        if (!dir.isEmpty() && !Path.of(dir).isAbsolute()) {
            throw new IllegalArgumentException("The recordings folder must be a full path on this server, such as /Users/shop/recordings.");
        }
        if (!s.phone.voiceUrl.matches("http://(127\\.0\\.0\\.1|localhost|\\[::1\\])(:\\d+)?/*")) {
            throw new IllegalArgumentException("The voice service must run on this machine, such as http://127.0.0.1:8587, so call audio never leaves it.");
        }
        if (!s.twilio.accountSid.isBlank() && !s.twilio.accountSid.trim().matches("AC[0-9a-fA-F]{32}")) {
            throw new IllegalArgumentException("A Twilio account SID starts with AC and has 32 more letters and digits.");
        }
        if (!s.twilio.publicUrl.isBlank() && !s.twilio.publicUrl.trim().matches("https://[^\\s/]+(:\\d+)?/*")) {
            throw new IllegalArgumentException("The public address must start with https://, such as https://spice-route.example.com.");
        }
        if (s.twilio.enabled && (s.twilio.accountSid.isBlank() || s.twilio.authToken.isBlank() || s.twilio.publicUrl.isBlank()
                || s.twilio.phoneNumber.isBlank())) {
            throw new IllegalArgumentException("To turn the phone line on, fill in the account SID, auth token, phone number and public address.");
        }
        if (!s.ollama.baseUrl.matches("https?://[^\\s/]+(:\\d+)?/*")) {
            throw new IllegalArgumentException("The Ollama address must look like http://127.0.0.1:11434.");
        }
    }

    static void normalize(AppSettings s) {
        s.business.name = s.business.name.trim();
        s.business.timeZone = s.business.timeZone.trim();
        s.business.currency = s.business.currency.trim().toUpperCase();
        s.business.callingCode = s.business.callingCode.trim();
        // Only the languages the assistant can speak yet; older settings had all six on.
        s.languages.enabled = Language.READY.stream().filter(s.languages.enabled::contains).toList();
        if (s.languages.enabled.isEmpty()) {
            s.languages.enabled = List.of("en");
        }
        if (!s.languages.enabled.contains(s.languages.greeting)) {
            s.languages.greeting = s.languages.enabled.get(0);
        }
        s.assistant.name = s.assistant.name.trim();
        s.assistant.instructions = s.assistant.instructions.trim();
        for (var texts : List.of(s.assistant.greeting, s.assistant.goodbye, s.assistant.closed)) {
            texts.replaceAll((k, v) -> v == null ? "" : v.trim().replaceAll("\\s+", " "));
            texts.values().removeIf(String::isEmpty);
        }
        for (AppSettings.Day d : s.hours.week) {
            d.open = OpeningHours.time(d.open).toString();
            d.close = d.close.trim().equals("24:00") ? "00:00" : OpeningHours.time(d.close).toString();
        }
        List<Role> roles = new ArrayList<>();
        for (Role r : Role.values()) {
            if (s.recording.playbackRoles.contains(r)) {
                roles.add(r);
            }
        }
        s.recording.playbackRoles = roles;
        String dir = expandHome(s.recording.storageDir.trim());
        s.recording.storageDir = dir.isEmpty() ? "" : Path.of(dir).normalize().toString();
        s.ollama.baseUrl = s.ollama.baseUrl.replaceAll("/+$", "");
        s.twilio.accountSid = s.twilio.accountSid.trim();
        s.twilio.authToken = s.twilio.authToken.trim();
        s.twilio.publicUrl = s.twilio.publicUrl.trim().replaceAll("/+$", "");
        s.twilio.phoneNumber = phone(s.twilio.phoneNumber, s.business.callingCode);
        s.twilio.transferNumber = phone(s.twilio.transferNumber, s.business.callingCode);
    }

    private static String phone(String raw, String callingCode) {
        String p = com.orderdesk.order.Phones.normalize(raw, callingCode);
        return p == null ? "" : p;
    }

    /** The auth token as shown to the owner: only its last four characters. */
    public static final String MASK = "••••";

    public static AppSettings masked(AppSettings s) {
        AppSettings copy = com.orderdesk.db.Json.read(com.orderdesk.db.Json.write(s), AppSettings.class);
        String t = copy.twilio.authToken;
        copy.twilio.authToken = t.isEmpty() ? "" : MASK + t.substring(Math.max(0, t.length() - 4));
        return copy;
    }

    /** A masked token saved back means "unchanged". */
    public void keepSecrets(String locationId, AppSettings next) {
        if (next.twilio.authToken.startsWith(MASK)) {
            next.twilio.authToken = get(locationId).twilio.authToken;
        }
    }

    private static String expandHome(String p) {
        return p.equals("~") || p.startsWith("~/") ? System.getProperty("user.home") + p.substring(1) : p;
    }
}
