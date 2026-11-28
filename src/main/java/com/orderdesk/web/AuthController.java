package com.orderdesk.web;

import com.orderdesk.auth.AuthFilter;
import com.orderdesk.auth.CurrentUser;
import com.orderdesk.auth.Sessions;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/auth")
public class AuthController {
    private final Sessions sessions;
    private final MeView me;

    public AuthController(Sessions sessions, MeView me) {
        this.sessions = sessions;
        this.me = me;
    }

    public record Login(String username, String password) {}

    @PostMapping("/login")
    public ResponseEntity<Map<String, Object>> login(@RequestBody Login req, HttpServletRequest http) {
        Sessions.Login l = sessions.login(req.username(), req.password(), http.getHeader("User-Agent"));
        return ResponseEntity.ok().header(HttpHeaders.SET_COOKIE, Cookies.session(l.token())).body(me.of(l.staff()));
    }

    @PostMapping("/logout")
    public ResponseEntity<Map<String, Boolean>> logout(HttpServletRequest req) {
        sessions.logout(AuthFilter.token(req));
        return ResponseEntity.ok().header(HttpHeaders.SET_COOKIE, Cookies.cleared()).body(Map.of("ok", true));
    }

    @GetMapping("/me")
    public Map<String, Object> me() {
        return me.of(CurrentUser.get());
    }
}
