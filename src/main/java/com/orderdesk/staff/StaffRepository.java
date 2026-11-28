package com.orderdesk.staff;

import com.orderdesk.db.Ids;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public class StaffRepository {
    private static final String COLUMNS = "id, location_id, username, name, role, active, created_at, updated_at";

    private final JdbcClient db;

    public StaffRepository(JdbcClient db) {
        this.db = db;
    }

    public long count() {
        return db.sql("SELECT COUNT(*) FROM staff").query(Long.class).single();
    }

    public List<Staff> list(String locationId) {
        return db.sql("SELECT " + COLUMNS + " FROM staff WHERE location_id = ? "
                        + "ORDER BY active DESC, CASE role WHEN 'OWNER' THEN 0 WHEN 'RECEPTIONIST' THEN 1 ELSE 2 END, name")
                .param(locationId).query(Staff.class).list();
    }

    public Optional<Staff> get(String locationId, String id) {
        return db.sql("SELECT " + COLUMNS + " FROM staff WHERE location_id = ? AND id = ?")
                .params(locationId, id).query(Staff.class).optional();
    }

    public Optional<Staff> byUsername(String locationId, String username) {
        return db.sql("SELECT " + COLUMNS + " FROM staff WHERE location_id = ? AND username = ?")
                .params(locationId, username).query(Staff.class).optional();
    }

    public Optional<String> passwordHash(String id) {
        return db.sql("SELECT password_hash FROM staff WHERE id = ?").param(id).query(String.class).optional();
    }

    public long activeOwners(String locationId) {
        return db.sql("SELECT COUNT(*) FROM staff WHERE location_id = ? AND role = 'OWNER' AND active = TRUE")
                .param(locationId).query(Long.class).single();
    }

    public Staff create(String locationId, String username, String name, Role role, String passwordHash) {
        long now = System.currentTimeMillis();
        Staff s = new Staff(Ids.next("stf"), locationId, username, name, role, true, now, now);
        db.sql("INSERT INTO staff (" + COLUMNS + ", password_hash) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)")
                .params(s.id(), locationId, username, name, role.name(), true, now, now, passwordHash).update();
        return s;
    }

    public void update(String id, String name, Role role, boolean active) {
        db.sql("UPDATE staff SET name = ?, role = ?, active = ?, updated_at = ? WHERE id = ?")
                .params(name, role.name(), active, System.currentTimeMillis(), id).update();
    }

    public void setPassword(String id, String passwordHash) {
        db.sql("UPDATE staff SET password_hash = ?, updated_at = ? WHERE id = ?")
                .params(passwordHash, System.currentTimeMillis(), id).update();
    }
}
