package com.orderdesk.call;

import com.orderdesk.config.AppSettings;

/**
 * How the assistant speaks on a call, in one language: its name, tone, and the owner's own greeting, goodbye and
 * closed message (blank for the built-in ones).
 */
public record Style(String name, AppSettings.Tone tone, String greeting, String goodbye, String closed) {
    public static final Style DEFAULT = new Style("", AppSettings.Tone.PROFESSIONAL, "", "", "");

    public static Style of(AppSettings.Assistant a, String language) {
        return new Style(a.name, a.tone, a.greeting.getOrDefault(language, ""), a.goodbye.getOrDefault(language, ""),
                a.closed.getOrDefault(language, ""));
    }
}
