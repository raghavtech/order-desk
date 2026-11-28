package com.orderdesk.staff;

import com.orderdesk.auth.Sessions;
import com.orderdesk.db.Audit;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** Staff accounts, managed by the owner. A shop always keeps at least one active owner. */
@Service
public class StaffService {
    private static final Pattern USERNAME = Pattern.compile("[a-z0-9][a-z0-9._-]{1,39}");

    private final StaffRepository repo;
    private final Sessions sessions;
    private final Audit audit;
    private final com.orderdesk.events.EventHub events;

    public StaffService(StaffRepository repo, Sessions sessions, Audit audit, com.orderdesk.events.EventHub events) {
        this.repo = repo;
        this.sessions = sessions;
        this.audit = audit;
        this.events = events;
    }

    public List<Staff> list(String locationId) {
        return repo.list(locationId);
    }

    public static String normalizeUsername(String raw) {
        String u = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        if (!USERNAME.matcher(u).matches()) {
            throw new IllegalArgumentException("Usernames are 2 to 40 characters: letters, digits, dots, dashes or underscores.");
        }
        return u;
    }

    static String cleanName(String raw) {
        String n = raw == null ? "" : raw.trim();
        if (n.isEmpty() || n.length() > 200) {
            throw new IllegalArgumentException("A name is needed, up to 200 characters.");
        }
        return n;
    }

    @Transactional
    public Staff create(Staff actor, String username, String name, Role role, String password) {
        String u = normalizeUsername(username);
        Passwords.check(password);
        if (role == null) {
            throw new IllegalArgumentException("Choose a role.");
        }
        if (repo.byUsername(actor.locationId(), u).isPresent()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Someone already has the username \"" + u + "\".");
        }
        Staff s = repo.create(actor.locationId(), u, cleanName(name), role, Passwords.hash(password));
        audit.log(actor.locationId(), actor.id(), "staff.create", s.username(), role.name());
        return s;
    }

    @Transactional
    public Staff update(Staff actor, String id, String name, Role role, boolean active) {
        Staff s = find(actor, id);
        if (role == null) {
            throw new IllegalArgumentException("Choose a role.");
        }
        boolean losesOwner = s.role() == Role.OWNER && s.active() && (role != Role.OWNER || !active);
        if (losesOwner && repo.activeOwners(actor.locationId()) <= 1) {
            throw new IllegalArgumentException("The shop needs at least one active owner. Make someone else an owner first.");
        }
        repo.update(id, cleanName(name), role, active);
        if (!active || role != s.role()) {
            // A deactivated account, or one whose permissions changed, signs in again.
            sessions.endAll(id);
            events.disconnect(id);
        }
        audit.log(actor.locationId(), actor.id(), "staff.update", s.username(),
                "role=" + role + " active=" + active);
        return find(actor, id);
    }

    /** The owner sets a new password for someone, which signs them out everywhere. */
    @Transactional
    public void resetPassword(Staff actor, String id, String password) {
        Staff s = find(actor, id);
        Passwords.check(password);
        repo.setPassword(id, Passwords.hash(password));
        sessions.endAll(id);
        audit.log(actor.locationId(), actor.id(), "staff.reset-password", s.username(), null);
    }

    /** Someone changes their own password. Their other sessions end; this one stays. */
    @Transactional
    public void changeOwnPassword(Staff me, String currentToken, String current, String next) {
        if (!Passwords.matches(current, repo.passwordHash(me.id()).orElse(null))) {
            throw new IllegalArgumentException("Your current password isn't right.");
        }
        Passwords.check(next);
        repo.setPassword(me.id(), Passwords.hash(next));
        sessions.endOthers(me.id(), currentToken);
        audit.log(me.locationId(), me.id(), "staff.change-password", me.username(), null);
    }

    private Staff find(Staff actor, String id) {
        return repo.get(actor.locationId(), id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No such staff account."));
    }
}
