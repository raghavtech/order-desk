package com.orderdesk.db;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.Optional;

/**
 * Shops. v1 runs one shop per server, so there is one location, created at setup. Every other table carries its id,
 * so a hosted version can serve many shops from one database.
 */
@Repository
public class Locations {
    public record Location(String id, String name, long createdAt) {}

    private final JdbcClient db;

    public Locations(JdbcClient db) {
        this.db = db;
    }

    /** The shop this server runs, or empty before setup. */
    public Optional<Location> primary() {
        return db.sql("SELECT id, name, created_at FROM location ORDER BY created_at LIMIT 1")
                .query(Location.class).optional();
    }

    public Location create(String name) {
        Location l = new Location(Ids.next("loc"), name, System.currentTimeMillis());
        db.sql("INSERT INTO location (id, name, created_at) VALUES (?, ?, ?)")
                .params(l.id(), l.name(), l.createdAt()).update();
        return l;
    }

    public void rename(String id, String name) {
        db.sql("UPDATE location SET name = ? WHERE id = ?").params(name, id).update();
    }
}
