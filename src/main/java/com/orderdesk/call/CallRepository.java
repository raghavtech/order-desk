package com.orderdesk.call;

import com.orderdesk.db.Ids;
import com.orderdesk.db.Json;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

/** Call records, their transcripts and callbacks. */
@Repository
public class CallRepository {
    public record Record(String id, String channel, String callerPhone, String language, long startedAt, Long endedAt, String stage,
                         String outcome, String handoffReason, String orderId, String takenOverBy, String startedBy, String cart,
                         String customerName, Integer orderNumber, int turns, String recording) {}

    public record Turn(String id, int seq, long at, String speaker, String text, String path, String trace, Integer millis) {}

    public record Callback(String id, String callId, String phone, String name, String reason, long createdAt, Long doneAt, String doneBy,
                           String doneByName) {}

    private final JdbcClient db;

    public CallRepository(JdbcClient db) {
        this.db = db;
    }

    public void create(String locationId, String id, String channel, String callerPhone, String language, long at, String startedBy) {
        db.sql("""
                INSERT INTO call_record (id, location_id, channel, caller_phone, language, started_at, stage, started_by, cart)
                VALUES (?, ?, ?, ?, ?, ?, 'ORDERING', ?, '[]')""")
                .params(id, locationId, channel, callerPhone, language, at, startedBy).update();
    }

    public void providerSid(String id, String sid) {
        db.sql("UPDATE call_record SET provider_sid = ? WHERE id = ?").params(sid, id).update();
    }

    public void recording(String id, String path) {
        db.sql("UPDATE call_record SET recording = ? WHERE id = ?").params(path, id).update();
    }

    public record Recording(String id, String recording) {}

    /** Recordings made before the cutoff, for the nightly clean-up. */
    public List<Recording> recordingsBefore(String locationId, long before) {
        return db.sql("SELECT id, recording FROM call_record WHERE location_id = ? AND started_at < ? AND recording IS NOT NULL")
                .params(locationId, before).query(Recording.class).list();
    }

    public void update(String id, Conversation c, String outcome, Long endedAt, String takenOverBy) {
        db.sql("""
                UPDATE call_record SET stage = ?, outcome = COALESCE(?, outcome), ended_at = COALESCE(?, ended_at),
                    handoff_reason = ?, order_id = COALESCE(?, order_id), taken_over_by = COALESCE(?, taken_over_by), cart = ?,
                    customer_name = ?
                WHERE id = ?""")
                .params(c.stage.name(), outcome, endedAt, c.handoffReason, c.orderId, takenOverBy, Json.write(c.cart), c.name, id)
                .update();
    }

    public void language(String id, String language) {
        db.sql("UPDATE call_record SET language = ? WHERE id = ?").params(language, id).update();
    }

    public void turn(String callId, int seq, String speaker, String text, String path, List<String> trace, Long millis) {
        db.sql("INSERT INTO call_turn (id, call_id, seq, at, speaker, text, path, trace, millis) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)")
                .params(Ids.next("ctn"), callId, seq, System.currentTimeMillis(), speaker, text.length() > 4000 ? text.substring(0, 4000) : text,
                        path, trace == null || trace.isEmpty() ? null : Json.write(trace), millis == null ? null : millis.intValue())
                .update();
    }

    private static final String RECORD = """
            SELECT c.id, c.channel, c.caller_phone, c.language, c.started_at, c.ended_at, c.stage, c.outcome, c.handoff_reason, c.order_id,
                   c.taken_over_by, c.started_by, c.cart, c.customer_name, o.number AS order_number,
                   (SELECT COUNT(*) FROM call_turn t WHERE t.call_id = c.id) AS turns, c.recording
            FROM call_record c LEFT JOIN orders o ON o.id = c.order_id""";

    public Optional<Record> get(String locationId, String id) {
        return db.sql(RECORD + " WHERE c.location_id = ? AND c.id = ?").params(locationId, id).query(Record.class).optional();
    }

    public List<Record> recent(String locationId, int limit) {
        return db.sql(RECORD + " WHERE c.location_id = ? ORDER BY c.started_at DESC LIMIT ?").params(locationId, limit).query(Record.class).list();
    }

    public List<Turn> turns(String callId) {
        return db.sql("SELECT id, seq, at, speaker, text, path, trace, millis FROM call_turn WHERE call_id = ? ORDER BY seq")
                .param(callId).query(Turn.class).list();
    }

    /** Calls left open by a restart can't continue; they're closed as abandoned. */
    public int closeOrphans(long now) {
        return db.sql("UPDATE call_record SET ended_at = ?, outcome = COALESCE(outcome, 'ABANDONED'), stage = 'ENDED' WHERE ended_at IS NULL")
                .param(now).update();
    }

    /** Deletes transcripts older than the cutoff, keeping the call record itself. */
    public int purgeTurns(String locationId, long before) {
        return db.sql("DELETE FROM call_turn WHERE call_id IN (SELECT id FROM call_record WHERE location_id = ? AND started_at < ?)")
                .params(locationId, before).update();
    }

    public String callback(String locationId, String callId, String phone, String name, String reason) {
        String id = Ids.next("cbk");
        db.sql("INSERT INTO callback (id, location_id, call_id, phone, name, reason, created_at) VALUES (?, ?, ?, ?, ?, ?, ?)")
                .params(id, locationId, callId, phone, name, reason, System.currentTimeMillis()).update();
        return id;
    }

    public List<Callback> openCallbacks(String locationId) {
        return db.sql("""
                SELECT b.id, b.call_id, b.phone, b.name, b.reason, b.created_at, b.done_at, b.done_by, s.name AS done_by_name
                FROM callback b LEFT JOIN staff s ON s.id = b.done_by
                WHERE b.location_id = ? AND (b.done_at IS NULL OR b.done_at > ?) ORDER BY b.created_at""")
                .params(locationId, System.currentTimeMillis() - 12 * 3600_000L).query(Callback.class).list();
    }

    public int doneCallback(String locationId, String id, String staffId) {
        return db.sql("UPDATE callback SET done_at = ?, done_by = ? WHERE id = ? AND location_id = ? AND done_at IS NULL")
                .params(System.currentTimeMillis(), staffId, id, locationId).update();
    }
}
