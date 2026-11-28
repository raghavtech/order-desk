package com.orderdesk.staff;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PasswordsTest {
    @Test
    void hashesMatchOnlyTheirPassword() {
        String h = Passwords.hash("tandoor-oven");
        assertThat(h).startsWith("pbkdf2-sha256$" + Passwords.ITERATIONS + "$");
        assertThat(Passwords.matches("tandoor-oven", h)).isTrue();
        assertThat(Passwords.matches("tandoor-oveN", h)).isFalse();
        assertThat(Passwords.matches(null, h)).isFalse();
        assertThat(Passwords.matches("x", "garbage")).isFalse();
    }

    @Test
    void samePasswordGetsDifferentSalts() {
        assertThat(Passwords.hash("tandoor-oven")).isNotEqualTo(Passwords.hash("tandoor-oven"));
    }

    @Test
    void shortPasswordsAreRefused() {
        assertThatThrownBy(() -> Passwords.check("short")).isInstanceOf(IllegalArgumentException.class);
    }
}
