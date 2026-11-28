package com.orderdesk.config;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeParseException;

/**
 * The shop's weekly opening hours. A day closes at its closing time, or after midnight when the closing time is at or
 * before the opening time (11:00 to 01:00), so an open spell that runs past midnight belongs to the day it started.
 */
public final class OpeningHours {
    private final AppSettings.Hours hours;
    private final ZoneId zone;

    public OpeningHours(AppSettings.Hours hours, ZoneId zone) {
        this.hours = hours;
        this.zone = zone;
    }

    /** One spell of opening: from and to, as instants in the shop's zone. */
    public record Spell(ZonedDateTime opens, ZonedDateTime closes) {}

    public boolean enabled() {
        return hours.enabled;
    }

    /** The spell that starts on this date, or null when the shop is closed that day. */
    public Spell on(LocalDate date) {
        AppSettings.Day d = hours.week.get(date.getDayOfWeek().getValue() - 1);
        if (d.closed) {
            return null;
        }
        LocalTime open = time(d.open);
        LocalTime close = time(d.close);
        ZonedDateTime from = ZonedDateTime.of(date, open, zone);
        ZonedDateTime to = ZonedDateTime.of(close.isAfter(open) ? date : date.plusDays(1), close, zone);
        return new Spell(from, to);
    }

    /** Whether the shop is open at this moment. Always true when hours are off. */
    public boolean openAt(long epochMillis) {
        if (!hours.enabled) {
            return true;
        }
        ZonedDateTime t = ZonedDateTime.ofInstant(java.time.Instant.ofEpochMilli(epochMillis), zone);
        for (LocalDate d : new LocalDate[] {t.toLocalDate().minusDays(1), t.toLocalDate()}) {
            Spell s = on(d);
            if (s != null && !t.isBefore(s.opens()) && t.isBefore(s.closes())) {
                return true;
            }
        }
        return false;
    }

    /** The spell the shop is in now, or null. */
    public Spell current(long epochMillis) {
        ZonedDateTime t = ZonedDateTime.ofInstant(java.time.Instant.ofEpochMilli(epochMillis), zone);
        for (LocalDate d : new LocalDate[] {t.toLocalDate().minusDays(1), t.toLocalDate()}) {
            Spell s = on(d);
            if (s != null && !t.isBefore(s.opens()) && t.isBefore(s.closes())) {
                return s;
            }
        }
        return null;
    }

    /** When the shop next opens after this moment, within a week; null if it's closed every day. */
    public ZonedDateTime nextOpening(long epochMillis) {
        ZonedDateTime t = ZonedDateTime.ofInstant(java.time.Instant.ofEpochMilli(epochMillis), zone);
        for (int i = 0; i <= 7; i++) {
            Spell s = on(t.toLocalDate().plusDays(i));
            if (s != null && s.opens().isAfter(t)) {
                return s.opens();
            }
        }
        return null;
    }

    public static LocalTime time(String hhmm) {
        String t = hhmm.trim();
        return t.equals("24:00") ? LocalTime.MIDNIGHT : LocalTime.parse(t.length() == 4 ? "0" + t : t);
    }

    /** Checks the week: seven days, times like 11:00. Throws with a message for the owner. */
    public static void validate(AppSettings.Hours h) {
        if (h.week.size() != 7) {
            throw new IllegalArgumentException("Opening hours need all seven days, Monday to Sunday.");
        }
        String[] days = {"Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday"};
        for (int i = 0; i < 7; i++) {
            AppSettings.Day d = h.week.get(i);
            try {
                LocalTime o = time(d.open);
                LocalTime c = time(d.close);
                if (!d.closed && o.equals(c)) {
                    throw new IllegalArgumentException(days[i] + " opens and closes at the same time. Mark it closed instead.");
                }
            } catch (DateTimeParseException e) {
                throw new IllegalArgumentException(days[i] + "'s hours must be times like 11:00 and 22:00.");
            }
        }
        if (h.enabled && h.week.stream().allMatch(d -> d.closed)) {
            throw new IllegalArgumentException("Every day is marked closed. Turn opening hours off instead, or open at least one day.");
        }
    }
}
