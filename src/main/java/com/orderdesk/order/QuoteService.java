package com.orderdesk.order;

import com.orderdesk.config.AppSettings;
import com.orderdesk.config.SettingsService;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Honest pickup times. The day is cut into 15-minute slots, each holding a set number of prep-minutes of work. An
 * order is booked into the slot its pickup time falls in. "As soon as possible" takes the earliest slot after the
 * order's own prep time that still has room. A requested time takes its slot if there's room, or the next one that
 * has. A slot with nothing booked always takes an order, so one big order can't be refused for ever.
 */
@Service
public class QuoteService {
    static final long SLOT = 15 * 60_000L;
    private static final long FIVE = 5 * 60_000L;
    private static final int LOOKAHEAD_SLOTS = 4 * 24;

    private final JdbcClient db;
    private final SettingsService settings;

    public QuoteService(JdbcClient db, SettingsService settings) {
        this.db = db;
        this.settings = settings;
    }

    record Booking(long promisedAt, int workMinutes) {}

    /** How long until the order can possibly be ready, and how much kitchen work it is. */
    public static int[] size(List<Cart.PricedLine> lines, int packingMinutes) {
        int longest = 0;
        int work = 0;
        for (Cart.PricedLine l : lines) {
            longest = Math.max(longest, l.prepMinutes());
            work += l.prepMinutes() * l.qty();
        }
        return new int[] {longest + packingMinutes, work};
    }

    public Quote quote(String locationId, List<Cart.PricedLine> lines, Long requestedAt, long now, String excludeOrderId) {
        AppSettings.Kitchen k = settings.get(locationId).kitchen;
        int[] size = size(lines, k.packingMinutes);
        Map<Long, Integer> load = load(locationId, now, excludeOrderId);
        return quote(size[0], size[1], requestedAt, now, load, k.slotCapacityMinutes, settings.zone(locationId));
    }

    public static Quote quote(int lead, int work, Long requestedAt, long now, Map<Long, Integer> load, int capacity, ZoneId zone) {
        long earliest = ceil5(now + lead * 60_000L);
        long asap = firstFree(earliest, work, load, capacity);
        if (requestedAt == null) {
            String msg = asap == earliest ? "Ready at " + time(asap, zone) + "."
                    : "The kitchen is busy, so the earliest is " + time(asap, zone) + ".";
            return new Quote(asap, now, lead, work, false, null, msg);
        }
        long wanted = ceil5(requestedAt);
        if (wanted < earliest) {
            return new Quote(asap, now, lead, work, false, false,
                    time(wanted, zone) + " is too soon. The earliest is " + time(asap, zone) + ".");
        }
        long at = firstFree(wanted, work, load, capacity);
        long fire = at - lead * 60_000L;
        boolean scheduled = fire > now;
        if (at == wanted) {
            return new Quote(at, scheduled ? fire : now, lead, work, scheduled, true, "Ready at " + time(at, zone) + ".");
        }
        return new Quote(at, scheduled ? fire : now, lead, work, scheduled, false,
                time(wanted, zone) + " is full. The nearest is " + time(at, zone) + ".");
    }

    /** The first time at or after {@code from} whose slot has room for the work. */
    static long firstFree(long from, int work, Map<Long, Integer> load, int capacity) {
        long slot = from / SLOT;
        for (int i = 0; i < LOOKAHEAD_SLOTS; i++, slot++) {
            int booked = load.getOrDefault(slot, 0);
            if (booked == 0 || booked + work <= capacity) {
                return i == 0 ? from : slot * SLOT;
            }
        }
        return slot * SLOT;
    }

    /** Booked work per slot, from orders not yet ready. */
    Map<Long, Integer> load(String locationId, long now, String excludeOrderId) {
        Map<Long, Integer> load = new HashMap<>();
        db.sql("""
                SELECT promised_at, work_minutes FROM orders
                WHERE location_id = ? AND state IN ('SCHEDULED', 'PLACED', 'IN_PROGRESS') AND promised_at >= ? AND id <> ?""")
                .params(locationId, now - SLOT, excludeOrderId == null ? "" : excludeOrderId)
                .query(Booking.class).list()
                .forEach(b -> load.merge(b.promisedAt() / SLOT, b.workMinutes(), Integer::sum));
        return load;
    }

    static long ceil5(long ms) {
        return ((ms + FIVE - 1) / FIVE) * FIVE;
    }

    static String time(long ms, ZoneId zone) {
        return DateTimeFormatter.ofPattern("h:mm a", Locale.US).format(Instant.ofEpochMilli(ms).atZone(zone));
    }
}
