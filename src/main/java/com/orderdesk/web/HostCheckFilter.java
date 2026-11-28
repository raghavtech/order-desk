package com.orderdesk.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.net.URI;
import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Only the shop's own screens should reach the app. The Host check stops DNS rebinding, the Origin check stops
 * cross-site POSTs from any other page open in a browser, and the CSP keeps the app from loading anything remote.
 * The allowed hosts are this machine's names, plus its LAN address when the start script opens it to the shop's
 * network.
 */
@Component
@Order(1)
public class HostCheckFilter extends OncePerRequestFilter {
    private static final String APP_CSP = "default-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data:; "
            + "media-src 'self' blob:; connect-src 'self'; object-src 'none'; frame-ancestors 'none'; base-uri 'self'; "
            + "form-action 'self'";

    private final Set<String> allowedHosts;

    public HostCheckFilter(@Value("${orderdesk.allowed-hosts}") String allowedHosts) {
        this.allowedHosts = Arrays.stream(allowedHosts.split(","))
                .map(h -> h.trim().toLowerCase(Locale.ROOT))
                .filter(h -> !h.isEmpty())
                .collect(Collectors.toSet());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        // Twilio reaches /twilio through the shop's public address. Those requests carry no cookies and prove
        // themselves with Twilio's signature (or the media stream's one-time token), so the host and origin checks,
        // which protect signed-in browsers, don't apply. Every other path stays local-only, even via the public host.
        if (req.getRequestURI().startsWith("/twilio/")) {
            res.setHeader("X-Content-Type-Options", "nosniff");
            chain.doFilter(req, res);
            return;
        }
        if (!allowedHosts.contains(req.getServerName().toLowerCase(Locale.ROOT))) {
            res.sendError(HttpServletResponse.SC_FORBIDDEN, "Host not allowed");
            return;
        }
        String origin = req.getHeader("Origin");
        if (origin != null && !sameHost(origin, req)) {
            res.sendError(HttpServletResponse.SC_FORBIDDEN, "Cross-origin request refused");
            return;
        }
        res.setHeader("X-Content-Type-Options", "nosniff");
        res.setHeader("Referrer-Policy", "no-referrer");
        res.setHeader("Content-Security-Policy", APP_CSP);
        chain.doFilter(req, res);
    }

    private static boolean sameHost(String origin, HttpServletRequest req) {
        try {
            URI uri = URI.create(origin);
            return req.getServerName().equalsIgnoreCase(uri.getHost()) && req.getServerPort() == effectivePort(uri);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static int effectivePort(URI uri) {
        if (uri.getPort() != -1) {
            return uri.getPort();
        }
        return "https".equals(uri.getScheme()) ? 443 : 80;
    }
}
