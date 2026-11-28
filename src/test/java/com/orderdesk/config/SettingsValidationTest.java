package com.orderdesk.config;

import com.orderdesk.staff.Role;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SettingsValidationTest {
    private static AppSettings valid() {
        AppSettings s = new AppSettings();
        s.business.name = "Spice Route";
        return s;
    }

    @Test
    void defaultsMatchTheDecisions() {
        AppSettings s = new AppSettings();
        assertThat(s.recording.enabled).isTrue();
        assertThat(s.recording.audioRetentionDays).isEqualTo(7);
        assertThat(s.recording.storageDir).isEmpty();
        assertThat(s.recording.playbackRoles).containsExactly(Role.OWNER);
        assertThat(s.transcripts.retentionDays).isEqualTo(30);
        assertThat(s.languages.enabled).containsExactly("en", "hi", "te", "ta", "kn", "es");
    }

    @Test
    void ownerAlwaysPlaysRecordings() {
        AppSettings s = valid();
        s.recording.playbackRoles = List.of(Role.RECEPTIONIST);
        assertThatThrownBy(() -> SettingsService.validate(s)).hasMessageContaining("owner");
    }

    @Test
    void recordingsFolderMustBeAbsolute() {
        AppSettings s = valid();
        s.recording.storageDir = "recordings";
        assertThatThrownBy(() -> SettingsService.validate(s)).hasMessageContaining("full path");
        s.recording.storageDir = "~/recordings";
        SettingsService.validate(s);
        SettingsService.normalize(s);
        assertThat(s.recording.storageDir).isEqualTo(System.getProperty("user.home") + "/recordings");
    }

    @Test
    void languagesMustBeSupportedAndIncludeTheGreeting() {
        AppSettings s = valid();
        s.languages.enabled = List.of("en", "fr");
        assertThatThrownBy(() -> SettingsService.validate(s)).hasMessageContaining("fr");
        s.languages.enabled = List.of("hi", "te");
        s.languages.greeting = "en";
        assertThatThrownBy(() -> SettingsService.validate(s)).hasMessageContaining("greeting");
    }

    @Test
    void normalizeKeepsAStableOrder() {
        AppSettings s = valid();
        s.languages.enabled = List.of("es", "en", "ta");
        s.recording.playbackRoles = List.of(Role.KITCHEN, Role.OWNER);
        s.business.currency = " inr ";
        SettingsService.validate(s);
        SettingsService.normalize(s);
        assertThat(s.languages.enabled).containsExactly("en", "ta", "es");
        assertThat(s.recording.playbackRoles).containsExactly(Role.OWNER, Role.KITCHEN);
        assertThat(s.business.currency).isEqualTo("INR");
    }

    @Test
    void badTimeZoneAndCurrencyAreRefused() {
        AppSettings s = valid();
        s.business.timeZone = "Mars/Olympus";
        assertThatThrownBy(() -> SettingsService.validate(s)).hasMessageContaining("time zone");
        s.business.timeZone = "Asia/Kolkata";
        s.business.currency = "RUPEES";
        assertThatThrownBy(() -> SettingsService.validate(s)).hasMessageContaining("currency");
    }

    @Test
    void changesListWhatChangedForTheAuditLog() {
        AppSettings a = valid();
        AppSettings b = valid();
        b.recording.audioRetentionDays = 14;
        b.recording.playbackRoles = List.of(Role.OWNER, Role.RECEPTIONIST);
        assertThat(SettingsService.changes(a, b)).containsExactly(
                "recording.audioRetentionDays: 7 → 14",
                "recording.playbackRoles: [\"OWNER\"] → [\"OWNER\",\"RECEPTIONIST\"]");
        assertThat(SettingsService.changes(a, valid())).isEmpty();
    }
}
