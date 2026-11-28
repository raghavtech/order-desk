package com.orderdesk.order;

import com.orderdesk.db.Ids;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.Optional;

/** Customers, keyed by phone number. Created or updated when an order with a phone number is placed. */
@Repository
public class CustomerRepository {
    public record Customer(String id, String phone, String name, String notes, boolean smsConsent, long firstSeen,
                           Long lastOrderAt, int orderCount) {}

    private final JdbcClient db;

    public CustomerRepository(JdbcClient db) {
        this.db = db;
    }

    public boolean optedOut(String locationId, String phone) {
        return db.sql("SELECT sms_opt_out FROM customer WHERE location_id = ? AND phone = ?").params(locationId, phone)
                .query(Boolean.class).optional().orElse(false);
    }

    /** STOP and START by text. A number we haven't seen becomes a customer, so the choice is remembered. */
    public void setOptOut(String locationId, String phone, boolean out) {
        int n = db.sql("UPDATE customer SET sms_opt_out = ? WHERE location_id = ? AND phone = ?").params(out, locationId, phone).update();
        if (n == 0) {
            db.sql("""
                    INSERT INTO customer (id, location_id, phone, name, notes, sms_consent, first_seen, order_count, sms_opt_out)
                    VALUES (?, ?, ?, '', '', FALSE, ?, 0, ?)""")
                    .params(Ids.next("cus"), locationId, phone, System.currentTimeMillis(), out).update();
        }
    }

    public Optional<Customer> byPhone(String locationId, String phone) {
        return db.sql("SELECT id, phone, name, notes, sms_consent, first_seen, last_order_at, order_count FROM customer WHERE location_id = ? AND phone = ?")
                .params(locationId, phone).query(Customer.class).optional();
    }

    /** Records an order for this phone number, returning the customer's id. */
    public String recordOrder(String locationId, String phone, String name, long at) {
        var existing = byPhone(locationId, phone);
        if (existing.isPresent()) {
            db.sql("UPDATE customer SET name = ?, last_order_at = ?, order_count = order_count + 1 WHERE id = ?")
                    .params(name, at, existing.get().id()).update();
            return existing.get().id();
        }
        String id = Ids.next("cus");
        db.sql("""
                INSERT INTO customer (id, location_id, phone, name, notes, sms_consent, first_seen, last_order_at, order_count)
                VALUES (?, ?, ?, ?, '', FALSE, ?, ?, 1)""")
                .params(id, locationId, phone, name, at, at).update();
        return id;
    }
}
