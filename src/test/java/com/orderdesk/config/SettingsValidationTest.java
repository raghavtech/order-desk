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
        // The languages the assistant can speak; Hindi, Kannada and Spanish come later.
        assertThat(s.languages.enabled).containsExactly("en", "te", "ta");
        assertThat(s.assistant.tone).isEqualTo(AppSettings.Tone.PROFESSIONAL);
        assertThat(s.hours.enabled).isFalse();
        assertThat(s.hours.week).hasSize(7);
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
    void openingHoursAndAssistantTexts() {
        AppSettings s = valid();
        s.hours.enabled = true;
        s.hours.week.get(0).open = "9am";
        assertThatThrownBy(() -> SettingsService.validate(s)).hasMessageContaining("Monday");
        s.hours.week.get(0).open = "9:00";
        s.hours.week.forEach(d -> d.closed = true);
        assertThatThrownBy(() -> SettingsService.validate(s)).hasMessageContaining("Every day");
        s.hours.week.get(4).closed = false;
        s.assistant.greeting.put("te", "  ");
        s.assistant.goodbye.put("en", "x".repeat(301));
        assertThatThrownBy(() -> SettingsService.validate(s)).hasMessageContaining("300");
        s.assistant.goodbye.put("en", "  Bye   now ");
        SettingsService.validate(s);
        SettingsService.normalize(s);
        assertThat(s.hours.week.get(0).open).isEqualTo("09:00");
        assertThat(s.assistant.greeting).doesNotContainKey("te");
        assertThat(s.assistant.goodbye.get("en")).isEqualTo("Bye now");
    }

    @Test
    void normalizeKeepsAStableOrder() {
        AppSettings s = valid();
        s.languages.enabled = List.of("es", "en", "ta");
        s.recording.playbackRoles = List.of(Role.KITCHEN, Role.OWNER);
        s.business.currency = " inr ";
        SettingsService.validate(s);
        SettingsService.normalize(s);
        // Languages that aren't ready yet are dropped.
        assertThat(s.languages.enabled).containsExactly("en", "ta");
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
