package com.orderdesk.call;

import com.orderdesk.config.Language;
import com.orderdesk.config.SettingsService;
import com.orderdesk.db.Audit;
import com.orderdesk.db.Json;
import com.orderdesk.menu.Menu;
import com.orderdesk.menu.MenuService;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Today's announcement and specials for the phone assistant. The owner and receptionists set them. */
@Service
public class TodayService {
    private final JdbcClient db;
    private final SettingsService settings;
    private final MenuService menus;
    private final Audit audit;
    private final Map<String, Today> cache = new ConcurrentHashMap<>();

    public TodayService(JdbcClient db, SettingsService settings, MenuService menus, Audit audit) {
        this.db = db;
        this.settings = settings;
        this.menus = menus;
        this.audit = audit;
    }

    public Today get(String locationId) {
        return cache.computeIfAbsent(locationId, id -> db.sql("SELECT json FROM assistant_today WHERE location_id = ?").param(id)
                .query(String.class).optional().map(j -> Json.MAPPER.readValue(j, Today.class)).orElse(Today.NONE));
    }

    /** The shop's date now, "2026-11-28". */
    public String date(String locationId) {
        return LocalDate.now(settings.zone(locationId)).toString();
    }

    /** What callers hear today, with expired parts left out. */
    public Today current(String locationId) {
        Today t = get(locationId);
        String d = date(locationId);
        Map<String, String> a = new LinkedHashMap<>();
        for (String lang : t.announcement().keySet()) {
            String s = t.announcementFor(lang, d);
            if (!s.isEmpty()) {
                a.put(lang, s);
            }
        }
        return new Today(a, t.announceUntil(), t.specialsOn(d), t.specialsOn(d).isEmpty() ? null : d);
    }

    /** Saves the announcement and specials. Specials are for today; the announcement lasts until its date. */
    public Today save(String locationId, String staffId, Map<String, String> announcement, String announceUntil, List<String> specials) {
        Map<String, String> a = new LinkedHashMap<>();
        if (announcement != null) {
            announcement.forEach((k, v) -> {
                if (!Language.NAMES.containsKey(k)) {
                    throw new IllegalArgumentException("\"" + k + "\" isn't a language code.");
                }
                String s = v == null ? "" : v.trim().replaceAll("\\s+", " ");
                if (s.length() > 300) {
                    throw new IllegalArgumentException("Keep the announcement under 300 characters; it's read to every caller.");
                }
                if (!s.isEmpty()) {
                    a.put(k, s);
                }
            });
        }
        String today = date(locationId);
        String until = announceUntil == null || announceUntil.isBlank() ? today : LocalDate.parse(announceUntil.trim()).toString();
        if (until.compareTo(today) < 0) {
            throw new IllegalArgumentException("The announcement's last day is in the past.");
        }
        Map<String, Menu.Item> items = menus.get(locationId).itemsById();
        List<String> ids = specials == null ? List.of() : specials.stream().distinct().toList();
        for (String id : ids) {
            if (!items.containsKey(id)) {
                throw new IllegalArgumentException("A special isn't on the menu any more. Pick it again.");
            }
        }
        if (ids.size() > 4) {
            throw new IllegalArgumentException("Pick up to 4 specials; callers hear them all.");
        }
        Today t = new Today(a, until, ids, ids.isEmpty() ? null : today);
        String json = Json.write(t);
        long now = System.currentTimeMillis();
        int n = db.sql("UPDATE assistant_today SET json = ?, updated_at = ?, updated_by = ? WHERE location_id = ?")
                .params(json, now, staffId, locationId).update();
        if (n == 0) {
            db.sql("INSERT INTO assistant_today (location_id, json, updated_at, updated_by) VALUES (?, ?, ?, ?)")
                    .params(locationId, json, now, staffId).update();
        }
        cache.put(locationId, t);
        audit.log(locationId, staffId, "assistant.today", null, "announcement " + (a.isEmpty() ? "none" : "until " + until)
                + "; specials " + ids.stream().map(id -> items.get(id).name()).toList());
        return current(locationId);
    }
}
