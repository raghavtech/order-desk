package com.orderdesk.call;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Turns what a caller said in Telugu or Tamil into the plain English words the parser reads. Native script is
 * romanized; the words that carry order meaning (numbers, yes and no, "that's all", "remove", spice, times) become
 * their English equivalents; dish names, which callers say in English anyway, are matched to the menu by sound; and
 * verb-final phrases are reordered ("naan తీసేయండి" → "remove naan").
 *
 * <p>The tables are written in Telugu and Tamil script and romanized when loaded, so they always agree with
 * {@link Indic#romanize}. Romanized Telugu or Tamil typed in Latin letters ("rendu biryani") works the same way.
 */
public final class Gloss {
    /** When any word of {@code any} (and, if given, any of {@code with}) is said, the utterance means {@code english}. */
    private record Trigger(Set<String> any, Set<String> with, String english, boolean prefix) {}

    private final Map<List<String>, String> table = new HashMap<>();
    /** The same, by sound: typed or recognised spellings vary ("ante" and "anthe", "rendu" and "rentu"). */
    private final Map<List<String>, String> bySound = new HashMap<>();
    private final List<Trigger> triggers = new ArrayList<>();
    private final Set<String> softNo = new HashSet<>();
    private final Set<String> pronouns = new HashSet<>();
    private final List<String> suffixes;
    private int longest = 1;

    private Gloss(String[][] words, List<String> suffixes) {
        this.suffixes = suffixes;
        for (String[] w : words) {
            List<String> key = key(w[0]);
            table.put(key, w[1]);
            bySound.putIfAbsent(key.stream().map(Indic::soundKey).toList(), w[1]);
            longest = Math.max(longest, key.size());
        }
    }

    private static List<String> key(String nativeWords) {
        return Words.tokens(Indic.romanize(nativeWords));
    }

    private static Set<String> keys(String... nativeWords) {
        Set<String> out = new HashSet<>();
        for (String w : nativeWords) {
            out.addAll(key(w));
            out.add(String.join("", key(w)));
        }
        return out;
    }

    private Gloss trigger(String english, boolean prefix, String[] any, String... with) {
        triggers.add(new Trigger(keys(any), with.length == 0 ? null : keys(with), english, prefix));
        return this;
    }

    /** Words for "don't want" that, after a dish, mean taking it off: "naan వద్దు". */
    private Gloss softNo(String... nativeWords) {
        softNo.addAll(keys(nativeWords));
        return this;
    }

    /** Words that are "I" at the start of a sentence before a number, and a dish elsewhere. */
    private Gloss pronoun(String... nativeWords) {
        pronouns.addAll(keys(nativeWords));
        return this;
    }

    /** The gloss for a language, or null for English and languages without one. */
    public static Gloss of(String language) {
        return switch (language == null ? "" : language) {
            case "te" -> TELUGU;
            case "ta" -> TAMIL;
            default -> null;
        };
    }

    /** One word heard on the call: its romanized form, and whether it was said in Telugu or Tamil script. */
    private record Tok(String text, boolean nativeScript) {}

    /** The caller's words as the parser should read them. */
    public String english(String said, Lexicon lexicon) {
        return english(said, lexicon, true);
    }

    /**
     * @param menu whether words that sound like menu words become those words; off while the caller is saying their
     *             name, which could sound like a dish ("Karthik", "garlic")
     */
    public String english(String said, Lexicon lexicon, boolean menu) {
        Lexicon lex = menu ? lexicon : null;
        List<List<Tok>> clauses = new ArrayList<>();
        for (String clause : said.split("[,.!?;।]+")) {
            List<Tok> toks = new ArrayList<>();
            for (String word : clause.trim().split("\\s+")) {
                boolean nativeScript = Indic.language(word) != null;
                for (String t : Words.tokens(Indic.romanize(word))) {
                    toks.add(new Tok(t, nativeScript));
                }
            }
            if (!toks.isEmpty()) {
                clauses.add(toks);
            }
        }
        List<String> all = clauses.stream().flatMap(List::stream).map(Tok::text).toList();
        for (Trigger t : triggers) {
            if (all.stream().anyMatch(t.any()::contains) && (t.with() == null || all.stream().anyMatch(t.with()::contains))) {
                if (!t.prefix()) {
                    String number = all.stream().filter(w -> w.matches("\\d{2,4}")).findFirst().orElse(null);
                    return number == null ? t.english() : t.english().replace("my order", "order " + number);
                }
                // "biryani ఎంత" → "how much is biryani"
                List<List<Tok>> rest = new ArrayList<>();
                for (List<Tok> c : clauses) {
                    rest.add(c.stream().filter(x -> !t.any().contains(x.text())).toList());
                }
                return (t.english() + " " + glossClauses(rest, lex)).trim();
            }
        }
        return glossClauses(clauses, lex);
    }

    private String glossClauses(List<List<Tok>> clauses, Lexicon lexicon) {
        List<String> menuWords = menuWords(lexicon);
        List<String> out = new ArrayList<>();
        for (List<Tok> clause : clauses) {
            List<String> words = new ArrayList<>();
            List<Boolean> soft = new ArrayList<>();
            for (int i = 0; i < clause.size(); ) {
                int len = Math.min(longest, clause.size() - i);
                String found = null;
                for (; len >= 1; len--) {
                    List<String> k = clause.subList(i, i + len).stream().map(Tok::text).toList();
                    found = table.get(k);
                    if (found == null) {
                        // Typed in Latin letters, long vowels are often doubled ("naaku", "aamaam"), and spellings vary.
                        found = table.get(k.stream().map(Gloss::shortVowels).toList());
                    }
                    if (found == null && k.stream().allMatch(x -> x.length() >= 3 && !Character.isDigit(x.charAt(0)))) {
                        found = bySound.get(k.stream().map(Indic::soundKey).toList());
                    }
                    if (found != null) {
                        break;
                    }
                }
                if (found != null) {
                    boolean isSoftNo = len == 1 && softNo.contains(clause.get(i).text());
                    for (String w : Words.tokens(found)) {
                        words.add(w);
                        soft.add(isSoftNo);
                    }
                    i += len;
                    continue;
                }
                Tok t = clause.get(i);
                if (i == 0 && clause.size() > 1 && pronouns.contains(t.text())) {
                    // Tamil "நான்" is "I" as well as naan: "நான் ஒரு biryani வேணும்".
                    String next = table.get(List.of(clause.get(1).text()));
                    if (next != null && (next.matches("\\d+.*") || next.equals("want") || next.equals("i"))) {
                        words.add("i");
                        soft.add(false);
                        i++;
                        continue;
                    }
                }
                words.add(t.nativeScript() ? snap(t.text(), menuWords) : t.text());
                soft.add(false);
                i++;
            }
            out.add(String.join(" ", reorder(words, soft)));
        }
        return String.join(", ", out.stream().filter(s -> !s.isBlank()).toList());
    }

    private static String shortVowels(String w) {
        return w.replace("aa", "a").replace("ee", "i").replace("ii", "i").replace("oo", "u").replace("uu", "u");
    }

    /** Verb-final to verb-first: "2 biryani and naan remove" → "2 biryani and remove naan". */
    private static List<String> reorder(List<String> words, List<Boolean> soft) {
        List<String> w = new ArrayList<>(words);
        // "naan వద్దు": a "no" after a dish takes it off.
        for (int i = 1; i < w.size(); i++) {
            if (soft.get(i) && w.get(i).equals("no") && !Words.FILLER.contains(w.get(i - 1)) && !w.get(i - 1).equals("no")) {
                w.set(i, "remove");
            }
        }
        for (int i = w.size() - 1; i > 0; i--) {
            String v = w.get(i);
            if (!(v.equals("remove") || v.equals("cancel")) || i != w.size() - 1 && !isClauseEnd(w, i)) {
                continue;
            }
            int to = i;
            while (to > 0 && !Set.of("no", "and", "also", "yes", "okay").contains(w.get(to - 1))) {
                to--;
            }
            if (to < i) {
                w.remove(i);
                w.add(to, v);
            }
        }
        // "pm 7" → "7 pm": the time words come before the hour in Telugu and Tamil.
        int ampm = w.indexOf("pm") >= 0 ? w.indexOf("pm") : w.indexOf("am");
        if (ampm >= 0) {
            for (int i = ampm + 1; i < w.size(); i++) {
                if (w.get(i).matches("\\d{1,2}")) {
                    int end = i + 1 < w.size() && w.get(i + 1).matches("\\d{2}") ? i + 2 : i + 1;
                    String marker = w.remove(ampm);
                    w.add(end - 1, marker);
                    break;
                }
            }
        }
        return w;
    }

    private static boolean isClauseEnd(List<String> w, int i) {
        return i + 1 < w.size() && Set.of("and", "also").contains(w.get(i + 1));
    }

    private List<String> menuWords(Lexicon lexicon) {
        Set<String> s = new HashSet<>();
        if (lexicon != null) {
            for (Lexicon.Entry e : lexicon.entries) {
                s.addAll(e.words());
            }
        }
        return new ArrayList<>(s);
    }

    /** A Telugu or Tamil spelling of a dish word, as the menu spells it: చికెన్ → "chiken" → "chicken". */
    private String snap(String heard, List<String> menuWords) {
        String best = closest(heard, menuWords);
        if (best != null) {
            return best;
        }
        for (String suffix : suffixes) {
            if (heard.length() > suffix.length() + 3 && heard.endsWith(suffix)) {
                best = closest(heard.substring(0, heard.length() - suffix.length()), menuWords);
                if (best != null) {
                    return best;
                }
            }
        }
        return heard;
    }

    private static String closest(String heard, List<String> menuWords) {
        String key = Indic.soundKey(heard);
        String best = null;
        int bestDistance = Integer.MAX_VALUE;
        for (String m : menuWords) {
            if (m.length() < 3 || Character.isDigit(m.charAt(0)) || !Indic.soundsLike(heard, m)) {
                continue;
            }
            int d = Words.distance(key, Indic.soundKey(m), 9);
            if (d < bestDistance) {
                best = m;
                bestDistance = d;
            }
        }
        return best;
    }

    // ---- Telugu ----

    private static final String[][] TE_WORDS = {
            // Numbers. Quantities, phone digits and times.
            {"ఒక", "1"}, {"ఒక్క", "1"}, {"ఒకటి", "1"}, {"ఒకటే", "1"}, {"రెండు", "2"}, {"రెండ్", "2"}, {"మూడు", "3"},
            {"నాలుగు", "4"}, {"ఐదు", "5"}, {"అయిదు", "5"}, {"ఆరు", "6"}, {"ఏడు", "7"}, {"ఎనిమిది", "8"},
            {"తొమ్మిది", "9"}, {"పది", "10"}, {"పదకొండు", "11"}, {"పన్నెండు", "12"}, {"పదిహేను", "15"},
            {"ఇరవై", "20"}, {"ముప్పై", "30"}, {"నలభై", "40"}, {"నలభై ఐదు", "45"}, {"సున్నా", "0"},
            {"ఒకటిన్నర", "1 30"}, {"రెండున్నర", "2 30"}, {"మూడున్నర", "3 30"}, {"నాలుగున్నర", "4 30"},
            {"ఐదున్నర", "5 30"}, {"ఆరున్నర", "6 30"}, {"ఏడున్నర", "7 30"}, {"ఎనిమిదిన్నర", "8 30"},
            {"తొమ్మిదిన్నర", "9 30"}, {"పదిన్నర", "10 30"}, {"పదకొండున్నర", "11 30"}, {"పన్నెండున్నర", "12 30"},
            {"గంటలకి", "oclock"}, {"గంటలకు", "oclock"}, {"గంటకి", "oclock"}, {"గంటలు", "oclock"}, {"గంటల", "oclock"},
            {"సాయంత్రం", "pm"}, {"రాత్రి", "pm"}, {"మధ్యాహ్నం", "pm"}, {"పొద్దున", "am"}, {"ఉదయం", "am"},
            {"నిమిషాల్లో", "minutes"}, {"నిమిషాలలో", "minutes"}, {"గంటలో", "hour"},
            {"వెంటనే", "asap"}, {"త్వరగా", "asap"}, {"ఇప్పుడే", "now"}, {"ఎప్పుడైనా", "whenever"},
            // Yes, no, done.
            {"అవును", "yes"}, {"అవునండి", "yes"}, {"ఆ అవును", "yes"}, {"సరే", "okay"}, {"సరేనండి", "okay"}, {"ఓకే", "okay"},
            {"సరిగ్గా", "correct"}, {"కరెక్ట్", "correct"}, {"కరెక్టే", "correct"}, {"పెట్టండి", "place it"},
            {"ఆర్డర్ పెట్టండి", "place it"}, {"కన్ఫర్మ్", "confirm"},
            {"వద్దు", "no"}, {"వద్దండి", "no"}, {"లేదు", "no"}, {"లేదండి", "no"}, {"లేవు", "no"}, {"కాదు", "no"},
            {"అంతే", "thats all"}, {"అంతేనండి", "thats all"}, {"అంతే చాలు", "thats all"}, {"చాలు", "thats all"},
            {"ఇంకేమీ వద్దు", "nothing else"}, {"ఇంకేం వద్దు", "nothing else"}, {"ఇంకేమి వద్దు", "nothing else"},
            {"ఇంక ఏమీ వద్దు", "nothing else"}, {"ఇంకా ఏమీ వద్దు", "nothing else"}, {"ఏమీ వద్దు", "nothing else"},
            {"అయిపోయింది", "thats all"},
            // Changing the order.
            {"తీసేయండి", "remove"}, {"తీసెయ్యండి", "remove"}, {"తీసేయి", "remove"}, {"తీసేయ్", "remove"},
            {"తీసివేయండి", "remove"}, {"ఆర్డర్ క్యాన్సిల్", "cancel my order"}, {"ఆర్డర్ క్యాన్సల్", "cancel my order"}, {"క్యాన్సిల్", "cancel"}, {"క్యాన్సల్", "cancel"}, {"మార్చండి", "change"},
            {"బదులు", "instead"}, {"బదులుగా", "instead"}, {"మొదటిది", "first"}, {"మొదటి", "first"},
            {"రెండోది", "second"}, {"రెండవది", "second"}, {"చివరిది", "last"},
            // Spice.
            {"తక్కువ కారం", "mild"}, {"కారం తక్కువ", "mild"}, {"ఎక్కువ కారం", "extra hot"}, {"కారం ఎక్కువ", "extra hot"},
            {"బాగా కారం", "extra hot"}, {"కారంగా", "hot"}, {"కారణంగా", "hot"} /* "because": how speech recognition often hears కారంగా */, {"కారం", "hot"}, {"మీడియం", "medium"}, {"స్పైసీ", "hot"},
            {"స్పైసీగా", "hot"}, {"మైల్డ్", "mild"},
            // Allergies.
            {"అలర్జీ", "allergy"}, {"అలెర్జీ", "allergy"}, {"పల్లీలు", "peanuts"}, {"పల్లీల", "peanuts"}, {"పల్లీ", "peanuts"},
            {"వేరుశెనగ", "peanuts"}, {"జీడిపప్పు", "cashews"}, {"పాలు", "milk"}, {"గుడ్డు", "egg"}, {"గుడ్లు", "eggs"},
            // Names and greetings.
            {"నా పేరు", "my name is"}, {"పేరు", "name is"}, {"పేరు మీద", "under"}, {"నమస్కారం", "hello"}, {"నమస్తే", "hello"},
            {"హలో", "hello"}, {"ధన్యవాదాలు", "thanks"}, {"థాంక్స్", "thanks"}, {"థాంక్యూ", "thank you"},
            {"మళ్ళీ చెప్పండి", "repeat"}, {"మళ్లీ చెప్పండి", "repeat"}, {"మళ్ళీ", "again"},
            // Words that carry no order meaning.
            {"నాకు", "i"}, {"మాకు", "we"}, {"నేను", "i"}, {"మేము", "we"}, {"కావాలి", "want"}, {"కావాలండి", "want"},
            {"ఇవ్వండి", "give me"}, {"ఇవ్వు", "give me"}, {"పంపండి", ""}, {"తీసుకుంటాను", "ill take"},
            {"చేయండి", ""}, {"చెయ్యండి", ""}, {"చేసి", ""}, {"కూడా", "also"}, {"ఇంకా", "also"}, {"ఇంక", "also"},
            {"మరియు", "and"}, {"అండ్", "and"}, {"కొంచెం", ""}, {"ప్లీజ్", "please"}, {"అండి", ""}, {"అన్నా", ""},
            {"గారు", ""}, {"ఆ", ""}, {"ఏ", ""}, {"ఉమ్", ""}, {"అది", "that"}, {"ఇది", "this"}, {"తో", "with"},
            {"ఆర్డర్", "order"}, {"పికప్", "pickup"}, {"కి", ""}, {"కు", ""}, {"గా", ""}, {"తెచ్చుకుంటాను", "pickup"},
            {"వస్తాను", ""}, {"వస్తా", ""}, {"తీసుకెళ్తాను", "pickup"}, {"ఉంది", ""}, {"ప్లేట్", "plate"},
    };

    static final Gloss TELUGU = new Gloss(TE_WORDS, List.of("లు", "లని", "కి", "కు", "ని", "ను", "తో").stream()
            .map(s -> Words.normalize(Indic.romanize("క్" + s)).substring(1)).toList())
            .softNo("వద్దు", "వద్దండి")
            .trigger("can i speak to a person", false, new String[] {"మనిషి", "మనిషితో", "మనుషులతో", "మేనేజర్", "ఓనర్",
                    "స్టాఫ్", "ఎవరితోనైనా", "ఎవరినైనా"}, "మాట్లాడాలి", "మాట్లాడతాను", "మాట్లాడొచ్చా", "కనెక్ట్", "ఇవ్వండి",
                    "పిలవండి", "కలపండి")
            .trigger("is my order ready", false, new String[] {"ఆర్డర్", "order"}, "ఎప్పుడు", "రెడీ", "ready", "అయిందా",
                    "అయ్యిందా", "ఎక్కడ", "స్టేటస్", "status", "ఎంతసేపు")
            .trigger("how much is", true, new String[] {"ఎంత", "ధర", "రేటు", "ఎంతండి"})
            .trigger("do you have", true, new String[] {"ఉందా", "ఉన్నాయా", "దొరుకుతుందా", "ఉంటుందా"});

    // ---- Tamil ----

    private static final String[][] TA_WORDS = {
            {"ஒரு", "1"}, {"ஒன்னு", "1"}, {"ஒன்று", "1"}, {"இரண்டு", "2"}, {"ரெண்டு", "2"}, {"மூன்று", "3"},
            {"மூணு", "3"}, {"நான்கு", "4"}, {"நாலு", "4"}, {"ஐந்து", "5"}, {"அஞ்சு", "5"}, {"ஆறு", "6"}, {"ஏழு", "7"},
            {"எட்டு", "8"}, {"ஒன்பது", "9"}, {"பத்து", "10"}, {"பதினொன்று", "11"}, {"பன்னிரண்டு", "12"},
            {"பதினைந்து", "15"}, {"இருபது", "20"}, {"முப்பது", "30"}, {"நாற்பது", "40"}, {"நாற்பத்தைந்து", "45"},
            {"பூஜ்யம்", "0"}, {"ஜீரோ", "0"},
            {"ஒன்றரை", "1 30"}, {"ரெண்டரை", "2 30"}, {"இரண்டரை", "2 30"}, {"மூன்றரை", "3 30"}, {"மூணரை", "3 30"},
            {"நாலரை", "4 30"}, {"ஐந்தரை", "5 30"}, {"அஞ்சரை", "5 30"}, {"ஆறரை", "6 30"}, {"ஏழரை", "7 30"},
            {"எட்டரை", "8 30"}, {"ஒன்பதரை", "9 30"}, {"பத்தரை", "10 30"},
            {"மணிக்கு", "oclock"}, {"மணி", "oclock"}, {"மணிக்குள்ள", "oclock"},
            {"சாயங்காலம்", "pm"}, {"மாலை", "pm"}, {"ராத்திரி", "pm"}, {"இரவு", "pm"}, {"மதியம்", "pm"}, {"காலை", "am"},
            {"நிமிஷத்துல", "minutes"}, {"நிமிடத்தில்", "minutes"}, {"நிமிஷம்", "minutes"},
            {"உடனே", "asap"}, {"சீக்கிரம்", "asap"}, {"சீக்கிரமா", "asap"}, {"இப்பவே", "now"}, {"இப்போ", "now"},
            {"ஆமாம்", "yes"}, {"ஆமா", "yes"}, {"ஆம்", "yes"}, {"சரி", "okay"}, {"சரிங்க", "okay"}, {"ஓகே", "okay"},
            {"கரெக்ட்", "correct"}, {"போடுங்க", "place it"}, {"ஆர்டர் போடுங்க", "place it"}, {"கன்ஃபர்ம்", "confirm"},
            {"வேண்டாம்", "no"}, {"வேணாம்", "no"}, {"இல்லை", "no"}, {"இல்ல", "no"}, {"இல்லீங்க", "no"},
            {"அவ்வளவுதான்", "thats all"}, {"அவ்வளவு தான்", "thats all"}, {"அவ்ளோதான்", "thats all"},
            {"அவ்ளோ தான்", "thats all"}, {"போதும்", "thats all"}, {"வேற ஒன்னும் வேண்டாம்", "nothing else"},
            {"வேறு எதுவும் வேண்டாம்", "nothing else"}, {"வேற எதுவும் வேண்டாம்", "nothing else"},
            {"ஒன்னும் வேண்டாம்", "nothing else"},
            {"எடுத்துடுங்க", "remove"}, {"எடுத்துருங்க", "remove"}, {"எடுத்துவிடுங்க", "remove"}, {"நீக்குங்க", "remove"},
            {"கேன்சல்", "cancel"}, {"ஆர்டர் கேன்சல்", "cancel my order"}, {"மாத்துங்க", "change"}, {"பதிலா", "instead"}, {"பதிலாக", "instead"},
            {"முதல்", "first"}, {"முதலாவது", "first"}, {"ரெண்டாவது", "second"}, {"இரண்டாவது", "second"}, {"கடைசி", "last"},
            {"காரம் கம்மியா", "mild"}, {"கம்மி காரம்", "mild"}, {"குறைவா காரம்", "mild"}, {"காரம் குறைவா", "mild"},
            {"ரொம்ப காரம்", "extra hot"}, {"அதிக காரம்", "extra hot"}, {"காரமா", "hot"}, {"காரம்", "hot"},
            {"மீடியம்", "medium"}, {"ஸ்பைசி", "hot"}, {"மைல்டு", "mild"}, {"மைல்ட்", "mild"},
            {"அலர்ஜி", "allergy"}, {"வேர்க்கடலை", "peanuts"}, {"கடலை", "peanuts"}, {"முந்திரி", "cashews"},
            {"பால்", "milk"}, {"முட்டை", "egg"},
            {"என் பெயர்", "my name is"}, {"என் பேரு", "my name is"}, {"பேரு", "name is"}, {"பெயர்", "name is"},
            {"பேர்ல", "under"}, {"வணக்கம்", "hello"}, {"ஹலோ", "hello"}, {"நன்றி", "thanks"}, {"தேங்க்ஸ்", "thanks"},
            {"திரும்ப சொல்லுங்க", "repeat"}, {"மறுபடியும்", "again"},
            {"எனக்கு", "i"}, {"எங்களுக்கு", "we"}, {"வேண்டும்", "want"}, {"வேணும்", "want"}, {"கொடுங்க", "give me"},
            {"குடுங்க", "give me"}, {"தாங்க", "give me"}, {"பண்ணுங்க", ""}, {"பண்ணி", ""}, {"செய்யுங்க", ""},
            {"கூட", "also"}, {"மற்றும்", "and"}, {"அப்புறம்", "and"}, {"கொஞ்சம்", ""}, {"ப்ளீஸ்", "please"},
            {"அண்ணா", ""}, {"சார்", ""}, {"அந்த", "the"}, {"இந்த", "this"}, {"ஆர்டர்", "order"}, {"பிக்கப்", "pickup"},
            {"வருவேன்", ""}, {"வரேன்", ""}, {"எடுத்துக்கிறேன்", "pickup"}, {"வேற", "also"}, {"இன்னும்", "also"},
            {"ஏதாவது", ""}, {"ப்ளேட்", "plate"}, {"க்கு", ""}, {"ஓட", "with"}, {"உடன்", "with"},
    };

    static final Gloss TAMIL = new Gloss(TA_WORDS, List.of("கள்", "களை", "க்கு", "ஐ", "ஓட").stream()
            .map(s -> Words.normalize(Indic.romanize("க்" + s)).substring(1)).toList())
            .softNo("வேண்டாம்", "வேணாம்")
            .pronoun("நான்")
            .trigger("can i speak to a person", false, new String[] {"ஆள்", "ஆள்கிட்ட", "மனுஷங்க", "மேனேஜர்", "ஓனர்",
                    "யாராவது", "யார்கிட்டயாவது", "ஸ்டாஃப்"}, "பேசணும்", "பேசலாமா", "பேச", "கனெக்ட்", "கொடுங்க", "கூப்பிடுங்க")
            .trigger("is my order ready", false, new String[] {"ஆர்டர்", "order"}, "எப்போ", "எப்ப", "ரெடி", "ready", "ஆச்சா",
                    "எங்கே", "ஸ்டேட்டஸ்", "status", "நேரம்")
            .trigger("how much is", true, new String[] {"எவ்வளவு", "விலை", "ரேட்", "எவ்ளோ"})
            .trigger("do you have", true, new String[] {"இருக்கா", "இருக்கிறதா", "கிடைக்குமா", "இருக்குதா"});
}
