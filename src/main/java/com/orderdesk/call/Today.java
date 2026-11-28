package com.orderdesk.call;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What the assistant tells callers today, set at the counter: an announcement ("We're out of lamb today", "10% off
 * biryanis this weekend") in each language, kept until a date, and the day's specials, which last only the day they
 * were set. Dates are the shop's local dates, "2026-11-28".
 *
 * @param announcement   by language code; English only is read to English callers only
 * @param announceUntil  the last day it's read; null or blank for today only
 * @param specials       menu item ids
 * @param specialsDate   the day the specials are for
 */
public record Today(Map<String, String> announcement, String announceUntil, List<String> specials, String specialsDate) {
    public static final Today NONE = new Today(Map.of(), null, List.of(), null);

    public Today {
        announcement = announcement == null ? Map.of() : new LinkedHashMap<>(announcement);
        specials = specials == null ? List.of() : List.copyOf(specials);
    }

    /** The announcement for a caller in this language on this date, or blank. */
    public String announcementFor(String language, String date) {
        if (announceUntil != null && !announceUntil.isBlank() && date.compareTo(announceUntil) > 0) {
            return "";
        }
        String a = announcement.get(language);
        return a == null ? "" : a.trim();
    }

    /** The specials, if they were set for this date. */
    public List<String> specialsOn(String date) {
        return date.equals(specialsDate) ? specials : List.of();
    }
}
