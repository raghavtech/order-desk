package com.orderdesk.web;

import com.orderdesk.auth.Sessions;
import org.springframework.http.ResponseCookie;

import java.time.Duration;

final class Cookies {
    private Cookies() {}

    /** Kept for 90 days so a kitchen screen survives a browser restart; the server decides when a session ends. */
    static String session(String token) {
        return ResponseCookie.from(Sessions.COOKIE, token).httpOnly(true).sameSite("Strict").path("/")
                .maxAge(Duration.ofDays(90)).build().toString();
    }

    static String cleared() {
        return ResponseCookie.from(Sessions.COOKIE, "").httpOnly(true).sameSite("Strict").path("/").maxAge(0).build().toString();
    }
}
