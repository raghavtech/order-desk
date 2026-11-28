package com.orderdesk.auth;

import com.orderdesk.staff.Role;
import com.orderdesk.staff.Staff;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.EnumSet;
import java.util.Set;

/**
 * Every API call needs a session, except signing in, first-run setup and the status check the start script uses.
 * Each path names the roles allowed to use it. Anything not listed is owner-only, so a new endpoint is closed until
 * someone opens it on purpose.
 */
@Component
@Order(2)
public class AuthFilter extends OncePerRequestFilter {
    public static final String USER = "orderdesk.user";

    static final Set<Role> ANYONE = EnumSet.allOf(Role.class);
    static final Set<Role> OWNER = EnumSet.of(Role.OWNER);
    static final Set<Role> FRONT = EnumSet.of(Role.OWNER, Role.RECEPTIONIST);
    private static final java.util.regex.Pattern AVAILABILITY = java.util.regex.Pattern.compile("/api/menu/(items|modifiers)/[\\w-]+/available");
    private static final java.util.regex.Pattern ORDER_ACTION = java.util.regex.Pattern.compile("/api/orders/[\\w-]+/actions");

    /** The roles a request allows, or null when it needs no sign-in at all. */
    static Set<Role> allowed(String method, String path) {
        if (!path.startsWith("/api/")) {
            return null;
        }
        if (path.equals("/api/auth/login") || path.equals("/api/setup")
                || (path.equals("/api/status") && method.equals("GET"))) {
            return null;
        }
        if (path.startsWith("/api/auth/") || path.equals("/api/me") || path.startsWith("/api/me/")) {
            return ANYONE;
        }
        if (path.equals("/api/events")) {
            return ANYONE;
        }
        if (path.equals("/api/calls") || path.startsWith("/api/calls/") || path.equals("/api/callbacks") || path.startsWith("/api/callbacks/")) {
            return FRONT;
        }
        if (path.startsWith("/api/assistant/")) {
            // Today's announcement and specials, and hearing what callers hear: the counter sets these too.
            return FRONT;
        }
        if (path.startsWith("/api/assistant/")) {
            // Today's announcement and specials, and hearing what callers hear: the counter sets these too.
            return FRONT;
        }
        if (path.equals("/api/menu") || path.equals("/api/menu/vocabulary")) {
            return method.equals("GET") ? ANYONE : OWNER;
        }
        if (AVAILABILITY.matcher(path).matches()) {
            return FRONT;
        }
        if (path.startsWith("/api/menu/")) {
            return OWNER;
        }
        if (path.equals("/api/orders") || path.startsWith("/api/orders/") || path.startsWith("/api/customers/")) {
            // The kitchen reads orders and moves tickets; which moves it may make is checked by the order service.
            if (method.equals("GET") && !path.equals("/api/orders/search") && !path.startsWith("/api/customers/")) {
                return ANYONE;
            }
            return ORDER_ACTION.matcher(path).matches() ? ANYONE : FRONT;
        }
        // Staff, settings, the audit log and system details.
        return OWNER;
    }

    private final Sessions sessions;

    public AuthFilter(Sessions sessions) {
        this.sessions = sessions;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        String path = req.getRequestURI().substring(req.getContextPath().length());
        Set<Role> roles = allowed(req.getMethod(), path);
        String token = token(req);
        Staff s = roles == null && token == null ? null : sessions.get(token);
        if (s != null) {
            req.setAttribute(USER, s);
        }
        if (roles != null) {
            if (s == null) {
                json(res, HttpServletResponse.SC_UNAUTHORIZED, "Please sign in.");
                return;
            }
            if (!roles.contains(s.role())) {
                json(res, HttpServletResponse.SC_FORBIDDEN, "Your role can't do that.");
                return;
            }
        }
        chain.doFilter(req, res);
    }

    public static String token(HttpServletRequest req) {
        if (req.getCookies() == null) {
            return null;
        }
        for (Cookie c : req.getCookies()) {
            if (Sessions.COOKIE.equals(c.getName())) {
                return c.getValue();
            }
        }
        return null;
    }

    private static void json(HttpServletResponse res, int status, String message) throws IOException {
        res.setStatus(status);
        res.setContentType("application/json");
        res.getWriter().write("{\"error\":\"" + message.replace("\"", "'") + "\"}");
    }
}
