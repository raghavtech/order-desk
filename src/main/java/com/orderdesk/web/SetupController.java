package com.orderdesk.web;

import com.orderdesk.auth.Sessions;
import com.orderdesk.config.AppSettings;
import com.orderdesk.config.SettingsService;
import com.orderdesk.db.Audit;
import com.orderdesk.db.Locations;
import com.orderdesk.staff.Passwords;
import com.orderdesk.staff.Role;
import com.orderdesk.staff.Staff;
import com.orderdesk.staff.StaffRepository;
import com.orderdesk.staff.StaffService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Map;

/**
 * First run: names the shop and creates the owner's account. It works only while there are no accounts, and only
 * from the server itself, so nobody else on the shop's network can claim the owner account first.
 */
@RestController
@RequestMapping("/api/setup")
public class SetupController {
    private final StaffRepository staff;
    private final Locations locations;
    private final SettingsService settings;
    private final Sessions sessions;
    private final Audit audit;
    private final MeView me;
    private final TransactionTemplate tx;

    public SetupController(StaffRepository staff, Locations locations, SettingsService settings, Sessions sessions,
                           Audit audit, MeView me, TransactionTemplate tx) {
        this.staff = staff;
        this.locations = locations;
        this.settings = settings;
        this.sessions = sessions;
        this.audit = audit;
        this.me = me;
        this.tx = tx;
    }

    @GetMapping
    public Map<String, Object> state(HttpServletRequest req) {
        return Map.of("required", staff.count() == 0, "fromServer", fromServer(req));
    }

    public record Setup(String shopName, String ownerName, String username, String password) {}

    @PostMapping
    public synchronized ResponseEntity<Map<String, Object>> setup(@RequestBody Setup req, HttpServletRequest http) {
        if (!fromServer(http)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Set up Order Desk from the server itself: open http://localhost on that machine.");
        }
        String shop = req.shopName() == null ? "" : req.shopName().trim();
        if (shop.isEmpty() || shop.length() > 200) {
            throw new IllegalArgumentException("Give the shop a name, up to 200 characters.");
        }
        String username = StaffService.normalizeUsername(req.username());
        Passwords.check(req.password());
        String name = req.ownerName() == null ? "" : req.ownerName().trim();
        if (name.isEmpty()) {
            throw new IllegalArgumentException("Give your name.");
        }
        Staff owner = tx.execute(status -> {
            if (staff.count() > 0) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "This shop is already set up. Sign in instead.");
            }
            var location = locations.primary().orElseGet(() -> locations.create(shop));
            AppSettings s = new AppSettings();
            s.business.name = shop;
            settings.save(location.id(), s, null);
            Staff o = staff.create(location.id(), username, name, Role.OWNER, Passwords.hash(req.password()));
            audit.log(location.id(), o.id(), "setup", shop, null);
            return o;
        });
        String token = sessions.start(owner, http.getHeader("User-Agent"));
        return ResponseEntity.ok().header(HttpHeaders.SET_COOKIE, Cookies.session(token)).body(me.of(owner));
    }

    static boolean fromServer(HttpServletRequest req) {
        try {
            return InetAddress.getByName(req.getRemoteAddr()).isLoopbackAddress();
        } catch (UnknownHostException e) {
            return false;
        }
    }
}
