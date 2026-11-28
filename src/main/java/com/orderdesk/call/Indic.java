package com.orderdesk.call;

import java.util.Locale;
import java.util.Map;

/**
 * Telugu and Tamil script in Latin letters, so the parser (which works on a-z tokens) can read what a caller said in
 * those languages. Vowel length is dropped ("biryānī" → "biryani"), which is how dish names and people's names are
 * usually spelled in English. Also a sound key for matching a romanized word against a menu word: Tamil script
 * doesn't tell "k" from "g" or "p" from "b", and speech recognition spells borrowed words loosely.
 */
public final class Indic {
    private Indic() {}

    private static final int TE = 0x0C00;
    private static final int TA = 0x0B80;

    /** Letters by offset in the script's Unicode block (the Indic blocks share a layout). */
    private static final Map<Integer, String> VOWELS = Map.ofEntries(
            Map.entry(0x05, "a"), Map.entry(0x06, "a"), Map.entry(0x07, "i"), Map.entry(0x08, "i"), Map.entry(0x09, "u"),
            Map.entry(0x0A, "u"), Map.entry(0x0B, "ru"), Map.entry(0x0E, "e"), Map.entry(0x0F, "e"), Map.entry(0x10, "ai"),
            Map.entry(0x12, "o"), Map.entry(0x13, "o"), Map.entry(0x14, "au"));
    private static final Map<Integer, String> SIGNS = Map.ofEntries(
            Map.entry(0x3E, "a"), Map.entry(0x3F, "i"), Map.entry(0x40, "i"), Map.entry(0x41, "u"), Map.entry(0x42, "u"),
            Map.entry(0x43, "ru"), Map.entry(0x46, "e"), Map.entry(0x47, "e"), Map.entry(0x48, "ai"), Map.entry(0x4A, "o"),
            Map.entry(0x4B, "o"), Map.entry(0x4C, "au"));
    private static final Map<Integer, String> CONSONANTS = Map.ofEntries(
            Map.entry(0x15, "k"), Map.entry(0x16, "kh"), Map.entry(0x17, "g"), Map.entry(0x18, "gh"), Map.entry(0x19, "n"),
            Map.entry(0x1A, "ch"), Map.entry(0x1B, "chh"), Map.entry(0x1C, "j"), Map.entry(0x1D, "jh"), Map.entry(0x1E, "n"),
            Map.entry(0x1F, "t"), Map.entry(0x20, "th"), Map.entry(0x21, "d"), Map.entry(0x22, "dh"), Map.entry(0x23, "n"),
            Map.entry(0x24, "th"), Map.entry(0x25, "th"), Map.entry(0x26, "d"), Map.entry(0x27, "dh"), Map.entry(0x28, "n"),
            Map.entry(0x29, "n"), Map.entry(0x2A, "p"), Map.entry(0x2B, "ph"), Map.entry(0x2C, "b"), Map.entry(0x2D, "bh"),
            Map.entry(0x2E, "m"), Map.entry(0x2F, "y"), Map.entry(0x30, "r"), Map.entry(0x31, "r"), Map.entry(0x32, "l"),
            Map.entry(0x33, "l"), Map.entry(0x34, "zh"), Map.entry(0x35, "v"), Map.entry(0x36, "sh"), Map.entry(0x37, "sh"),
            Map.entry(0x38, "s"), Map.entry(0x39, "h"));
    private static final int VIRAMA = 0x4D;
    private static final int ANUSVARA = 0x02;
    /** The visarga, and Tamil's ஃ, which sits in the same place. */
    private static final int VISARGA = 0x03;

    /** "te" or "ta" for text with Telugu or Tamil letters in it, else null. */
    public static String language(String text) {
        if (text == null) {
            return null;
        }
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (ch >= TE && ch < TE + 0x80) {
                return "te";
            }
            if (ch >= TA && ch < TA + 0x80) {
                return "ta";
            }
        }
        return null;
    }

    /** The text with Telugu and Tamil words in Latin letters; anything else is kept as it is. */
    public static String romanize(String text) {
        StringBuilder out = new StringBuilder(text.length() + 16);
        int n = text.length();
        for (int i = 0; i < n; i++) {
            char ch = text.charAt(i);
            int base = ch >= TE && ch < TE + 0x80 ? TE : ch >= TA && ch < TA + 0x80 ? TA : -1;
            if (base < 0) {
                out.append(ch);
                continue;
            }
            int off = ch - base;
            String cons = CONSONANTS.get(off);
            if (cons != null) {
                if (base == TA && off == 0x1A) {
                    cons = tamilCa(text, i, base);
                }
                out.append(cons);
                int next = i + 1 < n ? text.charAt(i + 1) - base : -1;
                if (next == VIRAMA) {
                    i++;
                } else if (SIGNS.containsKey(next)) {
                    out.append(SIGNS.get(next));
                    i++;
                } else {
                    out.append('a');
                }
                continue;
            }
            String v = VOWELS.get(off);
            if (v != null) {
                out.append(v);
            } else if (off == ANUSVARA) {
                // "m" before p, b and m and at the end of a word; "n" elsewhere: రెండు → rendu, కారం → karam.
                int next = i + 1 < n ? text.charAt(i + 1) - base : -1;
                String c = CONSONANTS.get(next);
                out.append(c == null || c.startsWith("p") || c.startsWith("b") || c.equals("m") ? "m" : "n");
            } else if (off == VISARGA) {
                out.append('h');
            } else if (off >= 0x66 && off <= 0x6F) {
                out.append((char) ('0' + off - 0x66));
            }
            // Other marks (length marks, the Telugu half-n) have no Latin letter.
        }
        // A doubled aspirate reads oddly in Latin letters: கார்த்திக் is "karthik", not "karththik".
        return out.toString().replaceAll("(th|dh|ch|sh|kh|gh|ph|bh)\\1", "$1");
    }

    /**
     * Tamil ச is "s" at the start of a word and between vowels (சமோசா samosa, சரி sari), and "ch" when doubled or
     * after ட் (பச்சை pachai, லட்சுமி Latchumi).
     */
    private static String tamilCa(String text, int i, int base) {
        int virama = base + VIRAMA;
        int ca = base + 0x1A;
        if (i + 2 < text.length() && text.charAt(i + 1) == virama && text.charAt(i + 2) == ca) {
            return ""; // the next ச says it
        }
        if (i >= 2 && text.charAt(i - 1) == virama && (text.charAt(i - 2) == ca || text.charAt(i - 2) == base + 0x1F)) {
            return "ch";
        }
        return "s";
    }

    /**
     * How a word sounds, roughly: aspiration, voicing, vowel length and doubled letters dropped. "biryani",
     * "biriyani" and Tamil's "piriyani" are close; "garlic" and "karlik" are the same, and so are "samosa" and
     * "chamocha".
     */
    public static String soundKey(String word) {
        String w = word.toLowerCase(Locale.ROOT);
        w = w.replace("ph", "f").replace("ck", "k").replace("ch", "C").replace("sh", "s").replace("zh", "l")
                .replace("q", "k").replace("x", "ks").replace("ee", "i").replace("oo", "u").replace("w", "v");
        StringBuilder b = new StringBuilder(w.length());
        for (int i = 0; i < w.length(); i++) {
            char c = w.charAt(i);
            char k = switch (c) {
                case 'h' -> i > 0 && "kgtdpbCjs".indexOf(w.charAt(i - 1)) >= 0 ? 0 : 'h';
                case 'c' -> 'k';
                case 'g' -> 'k';
                case 'b' -> 'p';
                case 'd' -> 't';
                // Tamil writes "s" and "ch" with one letter, and speech recognition mixes them up.
                case 'j', 'C', 's', 'z' -> 'c';
                case 'f' -> 'p';
                default -> c;
            };
            if (k != 0 && (b.isEmpty() || b.charAt(b.length() - 1) != k)) {
                b.append(k);
            }
        }
        return b.toString();
    }

    /** The consonants of a sound key: "pirani" → "prn". */
    static String skeleton(String key) {
        return key.replaceAll("[aeiouy]", "");
    }

    /** Whether a romanized word heard on the call sounds like a menu word. */
    static boolean soundsLike(String heard, String menuWord) {
        String a = soundKey(heard);
        String b = soundKey(menuWord);
        if (a.isEmpty() || b.isEmpty() || a.charAt(0) != b.charAt(0)) {
            return false;
        }
        if (a.equals(b)) {
            return true;
        }
        int len = Math.min(a.length(), b.length());
        int allowed = len >= 8 ? 2 : len >= 5 ? 1 : 0;
        if (allowed > 0 && Words.distance(a, b, allowed) <= allowed) {
            return true;
        }
        // Vowels drift most between languages ("butter" / "pattar"); three or more consonants in order are a
        // strong enough match.
        String sa = skeleton(a);
        String sb = skeleton(b);
        return sb.length() >= 3 && sa.equals(sb);
    }
}
