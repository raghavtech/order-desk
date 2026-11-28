package com.orderdesk.auth;

import com.orderdesk.staff.Role;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class AuthFilterTest {
    @Test
    void publicPaths() {
        assertThat(AuthFilter.allowed("POST", "/api/auth/login")).isNull();
        assertThat(AuthFilter.allowed("GET", "/api/status")).isNull();
        assertThat(AuthFilter.allowed("POST", "/api/setup")).isNull();
        assertThat(AuthFilter.allowed("GET", "/index.html")).isNull();
    }

    @Test
    void everyoneSignedInCanSeeThemselves() {
        assertThat(AuthFilter.allowed("GET", "/api/auth/me")).containsExactlyInAnyOrder(Role.values());
        // Today's announcement and specials are set at the counter; the persona is in the owner's settings.
        assertThat(AuthFilter.allowed("PUT", "/api/assistant/today")).containsExactlyInAnyOrder(Role.OWNER, Role.RECEPTIONIST);
        assertThat(AuthFilter.allowed("GET", "/api/assistant/preview")).containsExactlyInAnyOrder(Role.OWNER, Role.RECEPTIONIST);
        assertThat(AuthFilter.allowed("PUT", "/api/settings")).containsExactly(Role.OWNER);
        assertThat(AuthFilter.allowed("POST", "/api/me/password")).containsExactlyInAnyOrder(Role.values());
    }

    @Test
    void unlistedPathsAreOwnerOnly() {
        assertThat(AuthFilter.allowed("GET", "/api/settings")).containsExactly(Role.OWNER);
        assertThat(AuthFilter.allowed("POST", "/api/staff")).containsExactly(Role.OWNER);
        assertThat(AuthFilter.allowed("GET", "/api/something-new")).containsExactly(Role.OWNER);
        assertThat(AuthFilter.allowed("POST", "/api/status")).containsExactly(Role.OWNER);
    }
}
