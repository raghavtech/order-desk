package com.orderdesk.order;

import com.orderdesk.db.Ids;
import com.orderdesk.db.Json;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Repository
public class OrderRepository {
    private static final TypeReference<List<Cart.LineModifier>> MODS = new TypeReference<>() {};
    private static final String COLUMNS = """
            id, number, day, channel, state, customer_id, customer_name, phone, allergy_note, notes, requested_at,
            promised_at, fire_at, lead_minutes, work_minutes, placed_at, started_at, ready_at, picked_up_at,
            cancelled_at, cancel_reason, changed_at, subtotal_cents, tax_cents, total_cents, payment_state,
            created_by, call_id, updated_at, ready_sms_at""";

    private final JdbcClient db;

    public OrderRepository(JdbcClient db) {
        this.db = db;
    }

    record Row(String id, int number, String day, Order.Channel channel, Order.State state, String customerId,
               String customerName, String phone, String allergyNote, String notes, Long requestedAt, long promisedAt,
               long fireAt, int leadMinutes, int workMinutes, long placedAt, Long startedAt, Long readyAt,
               Long pickedUpAt, Long cancelledAt, String cancelReason, Long changedAt, long subtotalCents,
               long taxCents, long totalCents, Order.Payment paymentState, String createdBy, String callId,
               long updatedAt, Long readySmsAt) {}

    record LineRow(String id, String orderId, int lineNo, String itemId, String name, int qty, long unitPriceCents,
                   String modifiers, long lineTotalCents, String note, String stationId, String stationName,
                   String allergens, int prepMinutes) {}

    /**
     * Today's next order number, from 101. Numbers start again each day, but skip any number an unfinished order
     * from an earlier day still has, so no two orders on the board or the kitchen display share one. Runs inside the
     * placing transaction.
     */
    public int nextNumber(String locationId, String day) {
        java.util.Set<Integer> taken = new java.util.HashSet<>(db.sql("""
                SELECT number FROM orders WHERE location_id = ? AND day <> ?
                AND state IN ('SCHEDULED', 'PLACED', 'IN_PROGRESS', 'READY')""").params(locationId, day).query(Integer.class).list());
        Integer last = db.sql("SELECT last_number FROM order_counter WHERE location_id = ? AND day = ?").params(locationId, day)
                .query(Integer.class).optional().orElse(null);
        int next = last == null ? 101 : last + 1;
        while (taken.contains(next)) {
            next++;
        }
        if (next > 999) {
            next = 101;
            while (taken.contains(next)) {
                next++;
            }
        }
        if (last == null) {
            db.sql("INSERT INTO order_counter (location_id, day, last_number) VALUES (?, ?, ?)").params(locationId, day, next).update();
        } else {
            db.sql("UPDATE order_counter SET last_number = ? WHERE location_id = ? AND day = ?").params(next, locationId, day).update();
        }
        return next;
    }

    public void insert(String locationId, Order o) {
        db.sql("INSERT INTO orders (location_id, " + COLUMNS + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")
                .params(locationId, o.id(), o.number(), o.day(), o.channel().name(), o.state().name(), o.customerId(),
                        o.customerName(), o.phone(), o.allergyNote(), o.notes(), o.requestedAt(), o.promisedAt(), o.fireAt(),
                        o.leadMinutes(), o.workMinutes(), o.placedAt(), o.startedAt(), o.readyAt(), o.pickedUpAt(),
                        o.cancelledAt(), o.cancelReason(), o.changedAt(), o.subtotalCents(), o.taxCents(), o.totalCents(),
                        o.paymentState().name(), o.createdBy(), o.callId(), o.updatedAt(), o.readySmsAt())
                .update();
        insertLines(o.id(), o.lines());
    }

    /** Replaces the customer details, lines, totals and timing of an order that is being edited. */
    public void replaceContents(Order o) {
        db.sql("""
                UPDATE orders SET customer_id = ?, customer_name = ?, phone = ?, allergy_note = ?, notes = ?, requested_at = ?,
                    promised_at = ?, fire_at = ?, lead_minutes = ?, work_minutes = ?, state = ?, changed_at = ?,
                    subtotal_cents = ?, tax_cents = ?, total_cents = ?, updated_at = ?
                WHERE id = ?""")
                .params(o.customerId(), o.customerName(), o.phone(), o.allergyNote(), o.notes(), o.requestedAt(), o.promisedAt(),
                        o.fireAt(), o.leadMinutes(), o.workMinutes(), o.state().name(), o.changedAt(), o.subtotalCents(),
                        o.taxCents(), o.totalCents(), o.updatedAt(), o.id())
                .update();
        db.sql("DELETE FROM order_line WHERE order_id = ?").param(o.id()).update();
        insertLines(o.id(), o.lines());
    }

    private void insertLines(String orderId, List<Order.Line> lines) {
        for (Order.Line l : lines) {
            db.sql("""
                    INSERT INTO order_line (id, order_id, line_no, item_id, name, qty, unit_price_cents, modifiers, line_total_cents,
                        note, station_id, station_name, allergens, prep_minutes)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
                    .params(l.id(), orderId, l.lineNo(), l.itemId(), l.name(), l.qty(), l.unitPriceCents(), Json.write(l.modifiers()),
                            l.lineTotalCents(), l.note(), l.stationId(), l.stationName(), Json.write(l.allergens()), l.prepMinutes())
                    .update();
        }
    }

    /**
     * Moves an order to a new state only if it is still in one of the expected states, so two screens bumping the
     * same ticket at once can't both win. Returns whether it moved.
     */
    public boolean transition(String id, Collection<Order.State> from, Order.State to, String timeColumn, long now, String reason) {
        String in = String.join(",", from.stream().map(s -> "'" + s.name() + "'").toList());
        String set = timeColumn == null ? "" : ", " + timeColumn + " = " + now;
        return db.sql("UPDATE orders SET state = ?, updated_at = ?" + set + (reason != null ? ", cancel_reason = ?" : "")
                        + " WHERE id = ? AND state IN (" + in + ")")
                .params(reason != null ? new Object[] {to.name(), now, reason, id} : new Object[] {to.name(), now, id})
                .update() == 1;
    }

    public void readyTexted(String id, long at) {
        db.sql("UPDATE orders SET ready_sms_at = ? WHERE id = ?").params(at, id).update();
    }

    public void setPayment(String id, Order.Payment p, long now) {
        db.sql("UPDATE orders SET payment_state = ?, updated_at = ? WHERE id = ?").params(p.name(), now, id).update();
    }

    public void event(String orderId, String actorType, String actorId, String actorName, String type, Order.State from,
                      Order.State to, String detail) {
        db.sql("""
                INSERT INTO order_event (id, order_id, at, actor_type, actor_id, actor_name, type, from_state, to_state, detail)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
                .params(Ids.next("oev"), orderId, System.currentTimeMillis(), actorType, actorId, actorName, type,
                        from == null ? null : from.name(), to == null ? null : to.name(), detail)
                .update();
    }

    public List<Order.Event> events(String orderId) {
        return db.sql("SELECT id, at, actor_type, actor_id, actor_name, type, from_state, to_state, detail FROM order_event WHERE order_id = ? ORDER BY at, id")
                .param(orderId).query(Order.Event.class).list();
    }

    public Optional<Order> get(String locationId, String id) {
        List<Order> l = load("location_id = ? AND id = ?", locationId, id);
        return l.isEmpty() ? Optional.empty() : Optional.of(l.get(0));
    }

    /** Today's orders, plus any from earlier days that are still open or waiting to be collected. */
    public List<Order> board(String locationId, String day) {
        return load("location_id = ? AND (day = ? OR state IN ('SCHEDULED', 'PLACED', 'IN_PROGRESS', 'READY')) ORDER BY promised_at, number",
                locationId, day);
    }

    /** Orders waiting for or in the kitchen, and those made ready in the last hour, for recall. */
    public List<Order> kitchen(String locationId, long readySince) {
        return load("location_id = ? AND (state IN ('SCHEDULED', 'PLACED', 'IN_PROGRESS') OR (state = 'READY' AND ready_at >= ?)) ORDER BY promised_at, number",
                locationId, readySince);
    }

    public List<Order> search(String locationId, String phone, Integer number, String day, int limit) {
        if (number != null) {
            return load("location_id = ? AND number = ? AND day = ?", locationId, number, day);
        }
        return load("location_id = ? AND phone = ? ORDER BY placed_at DESC LIMIT " + Math.max(1, Math.min(limit, 50)), locationId, phone);
    }

    public record Due(String id, String locationId) {}

    public List<Due> dueToFire(long now) {
        return db.sql("SELECT id, location_id FROM orders WHERE state = 'SCHEDULED' AND fire_at <= ?").param(now).query(Due.class).list();
    }

    private List<Order> load(String where, Object... params) {
        List<Row> rows = db.sql("SELECT " + COLUMNS + " FROM orders WHERE " + where).params(params).query(Row.class).list();
        if (rows.isEmpty()) {
            return List.of();
        }
        Map<String, List<Order.Line>> lines = new HashMap<>();
        // Lines for all the orders at once; chunks keep the IN list well inside SQLite's limits.
        List<String> ids = rows.stream().map(Row::id).toList();
        for (int i = 0; i < ids.size(); i += 400) {
            List<String> chunk = ids.subList(i, Math.min(ids.size(), i + 400));
            String marks = String.join(",", chunk.stream().map(x -> "?").toList());
            db.sql("""
                    SELECT id, order_id, line_no, item_id, name, qty, unit_price_cents, modifiers, line_total_cents, note,
                           station_id, station_name, allergens, prep_minutes
                    FROM order_line WHERE order_id IN (""" + marks + ") ORDER BY order_id, line_no")
                    .params(chunk.toArray()).query(LineRow.class).list()
                    .forEach(r -> lines.computeIfAbsent(r.orderId(), k -> new ArrayList<>()).add(new Order.Line(r.id(), r.lineNo(),
                            r.itemId(), r.name(), r.qty(), r.unitPriceCents(), Json.read(r.modifiers(), MODS), r.lineTotalCents(),
                            r.note(), r.stationId(), r.stationName(), Json.strings(r.allergens()), r.prepMinutes())));
        }
        List<Order> out = new ArrayList<>(rows.size());
        for (Row r : rows) {
            List<Order.Line> ls = List.copyOf(lines.getOrDefault(r.id(), List.of()));
            out.add(new Order(r.id(), r.number(), r.day(), r.channel(), r.state(), r.customerId(), r.customerName(), r.phone(),
                    r.allergyNote(), r.notes(), r.requestedAt(), r.promisedAt(), r.fireAt(), r.leadMinutes(), r.workMinutes(),
                    r.placedAt(), r.startedAt(), r.readyAt(), r.pickedUpAt(), r.cancelledAt(), r.cancelReason(), r.changedAt(),
                    r.subtotalCents(), r.taxCents(), r.totalCents(), r.paymentState(), r.createdBy(), r.callId(), r.updatedAt(),
                    ls, warnings(ls, r.allergyNote()), r.readySmsAt()));
        }
        return out;
    }

    static List<Cart.AllergyWarning> warnings(List<Order.Line> lines, String note) {
        return CartValidator.warnings(lines.stream().map(l -> new Cart.PricedLine(l.itemId(), l.name(), l.qty(), l.unitPriceCents(),
                l.modifiers(), l.lineTotalCents(), l.note(), l.stationId(), l.stationName(), l.allergens(), l.prepMinutes())).toList(), note);
    }

    public static String newLineId() {
        return Ids.next("oln");
    }
}
