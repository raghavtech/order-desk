package com.orderdesk.auth;

import com.orderdesk.db.Audit;
import com.orderdesk.db.Locations;
import com.orderdesk.staff.Passwords;
import com.orderdesk.staff.Role;
import com.orderdesk.staff.Staff;
import com.orderdesk.staff.StaffRepository;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Sign-in sessions, kept in the database so a restart doesn't sign out the kitchen screens. Staff sessions end after
 * 12 hours without use; a kitchen device stays signed in for 90 days without use, since it's set up once and left
 * running. Only a SHA-256 hash of each token is stored. Repeated failures for a username slow down further attempts.
 */
@Component
public class Sessions {
    public static final String COOKIE = "OD_SESSION";
    static final Duration STAFF_IDLE = Duration.ofHours(12);
    static final Duration KITCHEN_IDLE = Duration.ofDays(90);
    /** How stale last-seen may get before a request writes it again, to avoid a write on every request. */
    private static final Duration TOUCH_EVERY = Duration.ofMinutes(5);
    private static final int MAX_FAILURES = 5;
    private static final Duration COOLDOWN = Duration.ofMinutes(1);
    private static final SecureRandom RANDOM = new SecureRandom();

    private final JdbcClient db;
    private final StaffRepository staff;
    private final Locations locations;
    private final Audit audit;
    private final Map<String, Failures> failures = new ConcurrentHashMap<>();

    record Failures(int count, Instant until) {}

    record Row(String staffId, long lastSeenAt, long expiresAt) {}

    public static class LoginException extends RuntimeException {
        public LoginException(String message) {
            super(message);
        }
    }

    public Sessions(JdbcClient db, StaffRepository staff, Locations locations, Audit audit) {
        this.db = db;
        this.staff = staff;
        this.locations = locations;
        this.audit = audit;
    }

    public record Login(String token, Staff staff) {}

    /** Signs in to this server's shop, or throws with a message safe to show. */
    public Login login(String username, String password, String userAgent) {
        String key = username == null ? "" : username.trim().toLowerCase(Locale.ROOT);
        Failures f = failures.get(key);
        if (f != null && f.count() >= MAX_FAILURES && Instant.now().isBefore(f.until())) {
            throw new LoginException("Too many failed attempts. Wait a minute and try again.");
        }
        var location = locations.primary().orElseThrow(() -> new LoginException("This shop isn't set up yet."));
        Staff s = staff.byUsername(location.id(), key).orElse(null);
        // Hash even for an unknown user, so timing doesn't reveal which usernames exist.
        String stored = s == null ? Passwords.DUMMY : staff.passwordHash(s.id()).orElse(Passwords.DUMMY);
        boolean ok = Passwords.matches(password, stored);
        if (s == null || !ok || !s.active()) {
            failures.merge(key, new Failures(1, Instant.now().plus(COOLDOWN)),
                    (a, b) -> new Failures(a.count() + 1, Instant.now().plus(COOLDOWN)));
            throw new LoginException("Wrong username or password.");
        }
        failures.remove(key);
        return new Login(start(s, userAgent), s);
    }

    /** A new session for someone who just proved who they are. */
    public String start(Staff s, String userAgent) {
        byte[] raw = new byte[32];
        RANDOM.nextBytes(raw);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        long now = System.currentTimeMillis();
        String ua = userAgent == null ? null : userAgent.substring(0, Math.min(300, userAgent.length()));
        db.sql("""
                INSERT INTO session (token_hash, staff_id, location_id, created_at, last_seen_at, expires_at, user_agent)
                VALUES (?, ?, ?, ?, ?, ?, ?)""")
                .params(hash(token), s.id(), s.locationId(), now, now, now + idle(s.role()).toMillis(), ua).update();
        audit.log(s.locationId(), s.id(), "auth.sign-in", s.username(), ua);
        return token;
    }

    /** The signed-in, active staff member, extending the session; or null. */
    public Staff get(String token) {
        if (token == null || token.isEmpty()) {
            return null;
        }
        String h = hash(token);
        Row row = db.sql("SELECT staff_id, last_seen_at, expires_at FROM session WHERE token_hash = ?")
                .param(h).query(Row.class).optional().orElse(null);
        if (row == null) {
            return null;
        }
        long now = System.currentTimeMillis();
        if (now > row.expiresAt()) {
            db.sql("DELETE FROM session WHERE token_hash = ?").param(h).update();
            return null;
        }
        Staff s = db.sql("SELECT id, location_id, username, name, role, active, created_at, updated_at FROM staff WHERE id = ?")
                .param(row.staffId()).query(Staff.class).optional().orElse(null);
        if (s == null || !s.active()) {
            db.sql("DELETE FROM session WHERE token_hash = ?").param(h).update();
            return null;
        }
        if (now - row.lastSeenAt() > TOUCH_EVERY.toMillis()) {
            db.sql("UPDATE session SET last_seen_at = ?, expires_at = ? WHERE token_hash = ?")
                    .params(now, now + idle(s.role()).toMillis(), h).update();
        }
        return s;
    }

    public void logout(String token) {
        if (token != null) {
            db.sql("DELETE FROM session WHERE token_hash = ?").param(hash(token)).update();
        }
    }

    public void endAll(String staffId) {
        db.sql("DELETE FROM session WHERE staff_id = ?").param(staffId).update();
    }

    public void endOthers(String staffId, String keepToken) {
        db.sql("DELETE FROM session WHERE staff_id = ? AND token_hash <> ?").params(staffId, hash(keepToken)).update();
    }

    @Scheduled(fixedDelay = 60 * 60 * 1000, initialDelay = 60 * 1000)
    public void purgeExpired() {
        db.sql("DELETE FROM session WHERE expires_at < ?").param(System.currentTimeMillis()).update();
    }

    static Duration idle(Role role) {
        return role == Role.KITCHEN ? KITCHEN_IDLE : STAFF_IDLE;
    }

    static String hash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
