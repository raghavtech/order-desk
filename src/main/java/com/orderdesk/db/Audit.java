package com.orderdesk.db;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.List;

/** An append-only log of who did what, for the owner to review. */
@Repository
public class Audit {
    public record Event(String id, long at, String staffId, String staffName, String action, String subject, String detail) {}

    private final JdbcClient db;

    public Audit(JdbcClient db) {
        this.db = db;
    }

    public void log(String locationId, String staffId, String action, String subject, String detail) {
        db.sql("INSERT INTO audit_event (id, location_id, at, staff_id, action, subject, detail) VALUES (?, ?, ?, ?, ?, ?, ?)")
                .params(Ids.next("aud"), locationId, System.currentTimeMillis(), staffId, action, subject, detail).update();
    }

    public List<Event> recent(String locationId, int limit) {
        return db.sql("""
                SELECT a.id, a.at, a.staff_id, s.name AS staff_name, a.action, a.subject, a.detail
                FROM audit_event a LEFT JOIN staff s ON s.id = a.staff_id
                WHERE a.location_id = ? ORDER BY a.at DESC LIMIT ?""")
                .params(locationId, limit).query(Event.class).list();
    }
}
