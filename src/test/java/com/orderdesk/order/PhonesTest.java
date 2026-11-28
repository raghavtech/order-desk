package com.orderdesk.order;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PhonesTest {
    @Test
    void normalizesToE164() {
        assertThat(Phones.normalize("(555) 201-3344", "1")).isEqualTo("+15552013344");
        assertThat(Phones.normalize("+1 555 201 3344", "1")).isEqualTo("+15552013344");
        assertThat(Phones.normalize("001 555 201 3344", "1")).isEqualTo("+15552013344");
        assertThat(Phones.normalize("098450 12345", "91")).isEqualTo("+919845012345");
        assertThat(Phones.normalize("98450 12345", "91")).isEqualTo("+919845012345");
        assertThat(Phones.normalize("  ", "1")).isNull();
    }

    @Test
    void refusesNonsense() {
        assertThatThrownBy(() -> Phones.normalize("12", "1")).hasMessageContaining("doesn't look like");
    }
}
