package com.orderdesk.call;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Names, phone numbers and pickup times as callers say them. */
public final class Spoken {
    private Spoken() {}

    private static final Map<String, String> DIGITS = Map.ofEntries(Map.entry("zero", "0"), Map.entry("oh", "0"), Map.entry("o", "0"),
            Map.entry("one", "1"), Map.entry("two", "2"), Map.entry("three", "3"), Map.entry("four", "4"), Map.entry("five", "5"),
            Map.entry("six", "6"), Map.entry("seven", "7"), Map.entry("eight", "8"), Map.entry("nine", "9"));
    private static final Map<String, Integer> HOURS = Map.ofEntries(Map.entry("one", 1), Map.entry("two", 2), Map.entry("three", 3),
            Map.entry("four", 4), Map.entry("five", 5), Map.entry("six", 6), Map.entry("seven", 7), Map.entry("eight", 8),
            Map.entry("nine", 9), Map.entry("ten", 10), Map.entry("eleven", 11), Map.entry("twelve", 12), Map.entry("noon", 12));
    private static final Map<String, Integer> MINUTES = Map.of("oh five", 5, "ten", 10, "fifteen", 15, "twenty", 20,
            "thirty", 30, "forty", 40, "forty five", 45, "fifty", 50, "twenty five", 25, "thirty five", 35);
    private static final Pattern NAME_PREFIX = Pattern.compile("^(it s|its|it is|my name is|my names|my name s|name is|names|"
            + "this is|im|i m|i am|under|put it under|the name is|for|its for|it s for|call me|yeah|yes|sure|ok|okay|uh|um|hi)\\s+");
    private static final Pattern NOT_A_NAME = Pattern.compile("\\b(yes|no|yeah|nope|okay|ok|thanks|thank|please|order|food|"
            + "allergy|minutes|pickup|ready|soon|possible)\\b");

    /** A caller's name from "it's Sam", "Sam Patel", "under Priya". Null if it doesn't sound like a name. */
    public static String name(String said) {
        String n = Words.normalize(said);
        String prev;
        do {
            prev = n;
            n = NAME_PREFIX.matcher(n).replaceFirst("");
        } while (!n.equals(prev));
        n = n.replaceAll("\\b(please|thanks|thank you)\\b", "").trim();
        if (n.isEmpty() || n.matches(".*\\d.*") || NOT_A_NAME.matcher(n).find()) {
            return null;
        }
        String[] words = n.split(" ");
        if (words.length > 3) {
            return null;
        }
        StringBuilder b = new StringBuilder();
        for (String w : words) {
            if (!b.isEmpty()) {
                b.append(' ');
            }
            b.append(Character.toUpperCase(w.charAt(0))).append(w.substring(1));
        }
        return b.toString();
    }

    /** The digits in "five five five, two oh one, three three four four" or "555-201-3344". */
    public static String digits(String said) {
        StringBuilder b = new StringBuilder();
        String[] words = Words.normalize(said).split(" ");
        for (int i = 0; i < words.length; i++) {
            String w = words[i];
            if (w.matches("\\d+")) {
                b.append(w);
            } else if (DIGITS.containsKey(w)) {
                b.append(DIGITS.get(w));
            } else if ((w.equals("double") || w.equals("triple")) && i + 1 < words.length) {
                String d = words[i + 1].matches("\\d") ? words[i + 1] : DIGITS.get(words[i + 1]);
                if (d != null) {
                    b.append(d.repeat(w.equals("double") ? 2 : 3));
                    i++;
                }
            }
        }
        return b.toString();
    }

    /**
     * A pickup time from "7:30", "seven thirty", "half past seven", "7 pm", "in 45 minutes". Times without am or pm
     * are taken as the next such time within twelve hours, since a takeaway is asked about today's evening, not 7 am.
     * Null if no time was said.
     */
    public static Long time(String said, long now, ZoneId zone) {
        String n = Words.normalize(said);
        ZonedDateTime base = ZonedDateTime.ofInstant(java.time.Instant.ofEpochMilli(now), zone);
        Matcher in = Pattern.compile("\\bin (an|one|half an|\\d+|ten|fifteen|twenty|thirty|forty|forty five|forty-five) ?(hour|hours|minutes|mins|min)\\b").matcher(n);
        if (in.find()) {
            String q = in.group(1);
            int amount = switch (q) {
                case "an", "one" -> 1;
                case "half an" -> 30;
                case "ten" -> 10;
                case "fifteen" -> 15;
                case "twenty" -> 20;
                case "thirty" -> 30;
                case "forty" -> 40;
                case "forty five", "forty-five" -> 45;
                default -> Integer.parseInt(q);
            };
            boolean hours = in.group(2).startsWith("hour") && !q.equals("half an");
            return now + (hours ? amount * 60L : amount) * 60_000L;
        }
        Integer hour = null;
        int minute = 0;
        Matcher m = Pattern.compile("\\b(\\d{1,2})(?::| )?(\\d{2})?\\s*(am|pm|a m|p m)?\\b").matcher(n);
        Matcher half = Pattern.compile("\\b(half|quarter) (past|to) (\\w+)\\b").matcher(n);
        String ampm = null;
        if (half.find() && HOURS.containsKey(half.group(3))) {
            hour = HOURS.get(half.group(3));
            int mins = half.group(1).equals("half") ? 30 : 15;
            if (half.group(2).equals("to")) {
                hour = hour - 1 == 0 ? 12 : hour - 1;
                minute = 60 - mins;
            } else {
                minute = mins;
            }
        } else if (m.find()) {
            int h = Integer.parseInt(m.group(1));
            if (h < 1 || h > 23) {
                return null;
            }
            hour = h;
            minute = m.group(2) == null ? 0 : Integer.parseInt(m.group(2));
            ampm = m.group(3);
        } else {
            for (var e : HOURS.entrySet()) {
                Matcher w = Pattern.compile("\\b" + e.getKey() + "(?: (oh five|ten|fifteen|twenty five|twenty|thirty five|thirty|forty five|forty|fifty))?(?: (o clock|oclock))?\\s*(am|pm|a m|p m)?\\b").matcher(n);
                if (w.find()) {
                    hour = e.getValue();
                    minute = w.group(1) == null ? 0 : MINUTES.get(w.group(1));
                    ampm = w.group(3);
                    break;
                }
            }
        }
        if (hour == null || minute > 59) {
            return null;
        }
        LocalDate day = base.toLocalDate();
        if (ampm != null) {
            boolean pm = ampm.startsWith("p");
            int h = hour % 12 + (pm ? 12 : 0);
            ZonedDateTime t = ZonedDateTime.of(day, LocalTime.of(h, minute), zone);
            return t.toInstant().toEpochMilli();
        }
        if (hour > 12) {
            return ZonedDateTime.of(day, LocalTime.of(hour, minute), zone).toInstant().toEpochMilli();
        }
        // The next time this clock reading comes round, within twelve hours.
        ZonedDateTime am = ZonedDateTime.of(day, LocalTime.of(hour % 12, minute), zone);
        for (int k = 0; k < 4; k++) {
            ZonedDateTime t = am.plusHours(12L * k);
            if (t.toInstant().toEpochMilli() > now) {
                return t.toInstant().toEpochMilli();
            }
        }
        return null;
    }

    public static String lastFour(String phone) {
        return phone == null || phone.length() < 4 ? null : phone.substring(phone.length() - 4);
    }

    static String lower(String s) {
        return s.toLowerCase(Locale.ROOT);
    }
}
