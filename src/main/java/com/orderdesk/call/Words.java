package com.orderdesk.call;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turning spoken English into tokens the parser can match: lower case, no punctuation, number words as digits.
 * Other languages will get their own word lists; the parser itself works on tokens.
 */
public final class Words {
    private Words() {}

    static final Map<String, Integer> NUMBERS = Map.ofEntries(
            Map.entry("a", 1), Map.entry("an", 1), Map.entry("one", 1), Map.entry("single", 1), Map.entry("another", 1),
            Map.entry("two", 2), Map.entry("to", 2), Map.entry("too", 2), Map.entry("couple", 2), Map.entry("double", 2), Map.entry("pair", 2),
            Map.entry("three", 3), Map.entry("four", 4), Map.entry("for", 4), Map.entry("five", 5), Map.entry("six", 6),
            Map.entry("seven", 7), Map.entry("eight", 8), Map.entry("nine", 9), Map.entry("ten", 10), Map.entry("eleven", 11),
            Map.entry("twelve", 12), Map.entry("dozen", 12), Map.entry("fifteen", 15), Map.entry("twenty", 20));

    /** Number words that are also ordinary words: they count only right before something on the menu. */
    static final Set<String> WEAK_NUMBERS = Set.of("a", "an", "to", "too", "for", "another", "pair", "couple", "double", "single");

    /** Words that carry no order meaning, so leaving them unexplained doesn't make an utterance unclear. */
    static final Set<String> FILLER = Set.copyOf(java.util.Arrays.asList(
            "i", "id", "ill", "im", "ive", "we", "wed", "well", "were", "you", "your", "me", "my", "us", "our", "it", "its", "that", "thats",
            "this", "these", "those", "them", "they", "he", "she", "the", "a", "an", "some", "any", "of", "for", "to", "too", "on",
            "in", "at", "as", "and", "also", "plus", "with", "w", "or", "but", "so", "then", "just", "like", "would", "could",
            "can", "may", "might", "will", "shall", "should", "get", "got", "have", "has", "had", "want", "wanted", "wanna", "need",
            "take", "do", "does", "did", "be", "is", "are", "was", "please", "pls", "thanks", "thank", "um", "uh", "umm", "er",
            "erm", "hmm", "hi", "hello", "hey", "yeah", "yes", "ok", "okay", "alright", "oh", "ah", "lets", "let", "gonna",
            "go", "put", "add", "order", "ordering", "pickup", "pick", "up", "collection", "takeaway", "takeout", "food",
            "give", "gimme", "start", "too", "as", "well", "same", "time", "today", "tonight", "now", "here", "there",
            "good", "great", "cool", "perfect", "sure", "right", "yep", "yup", "yeah", "kind", "sort", "maybe", "think",
            "guess", "lot", "bit", "little", "both", "each", "all", "every", "those", "plate", "portion", "portions",
            "order", "orders", "piece", "pieces", "side", "sides", "extra", "also", "including", "include", "aswell",
            "sorry", "actually", "instead", "rather", "mean", "meant", "make", "change", "switch", "swap", "more", "one", "ones",
            "spicy", "spice", "level", "style", "please", "hun", "mate", "sir", "maam", "dear", "boss", "bro", "how", "about", "what",
            "try", "having", "go", "for", "ill", "lets", "fine", "nice", "cool", "awesome", "today", "thankyou", "size", "asked", "ask",
            "told", "tell", "said", "say", "already", "mentioned", "earlier", "before", "again", "well"));

    private static final Pattern DIGITS = Pattern.compile("\\d+");

    public static String normalize(String text) {
        String t = text.toLowerCase(Locale.ROOT)
                .replace("&", " and ")
                .replaceAll("['’`]", "")
                .replaceAll("(\\d+)\\s*x\\b", "$1 ")
                .replaceAll("[^a-z0-9:]+", " ")
                .trim();
        return t.replaceAll("\\s+", " ");
    }

    public static List<String> tokens(String text) {
        String n = normalize(text);
        List<String> out = new ArrayList<>();
        for (String t : n.split(" ")) {
            if (!t.isEmpty()) {
                out.add(t);
            }
        }
        return out;
    }

    /** The number a token stands for, or null. */
    static Integer number(String token) {
        if (DIGITS.matcher(token).matches()) {
            return token.length() > 3 ? null : Integer.parseInt(token);
        }
        return NUMBERS.get(token);
    }

    /** "tikkas" and "tikka", "samosas" and "samosa", count as the same word. */
    static String stem(String t) {
        if (t.length() > 4 && t.endsWith("es") && !t.endsWith("ses")) {
            return t.substring(0, t.length() - 2);
        }
        if (t.length() > 3 && t.endsWith("s") && !t.endsWith("ss")) {
            return t.substring(0, t.length() - 1);
        }
        return t;
    }

    /** Whether a heard word matches a menu word, allowing a plural and a slip of speech recognition in longer words. */
    static boolean same(String heard, String menu) {
        if (heard.equals(menu)) {
            return true;
        }
        String a = stem(heard);
        String b = stem(menu);
        if (a.equals(b)) {
            return true;
        }
        if (Character.isDigit(heard.charAt(0)) || Character.isDigit(menu.charAt(0))) {
            return false;
        }
        int len = Math.min(a.length(), b.length());
        int longer = Math.max(a.length(), b.length());
        int allowed = len >= 8 ? 2 : len >= 5 || len >= 4 && longer >= 5 ? 1 : 0;
        return allowed > 0 && a.charAt(0) == b.charAt(0) && distance(a, b, allowed) <= allowed;
    }

    /** Levenshtein distance, giving up once it passes the limit. */
    static int distance(String a, String b, int limit) {
        if (Math.abs(a.length() - b.length()) > limit) {
            return limit + 1;
        }
        int[] prev = new int[b.length() + 1];
        int[] cur = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) {
            prev[j] = j;
        }
        for (int i = 1; i <= a.length(); i++) {
            cur[0] = i;
            int best = cur[0];
            for (int j = 1; j <= b.length(); j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
                best = Math.min(best, cur[j]);
            }
            if (best > limit) {
                return limit + 1;
            }
            int[] t = prev;
            prev = cur;
            cur = t;
        }
        return prev[b.length()];
    }

    // Whole-utterance meanings, checked before any menu parsing.

    static final Pattern YES = Pattern.compile("\\b(yes|yeah|yep|yup|ya|yah|correct|right|sure|ok|okay|alright|all right|exactly|"
            + "sounds good|perfect|great|go ahead|please do|do it|that works|thats right|thats correct|affirmative|absolutely|definitely|"
            + "of course|yes please|place it|confirm)\\b");
    static final Pattern NO = Pattern.compile("\\b(no|nope|nah|not really|negative|wrong|incorrect|thats not right|hold on|wait|"
            + "dont|do not|not yet)\\b");
    static final Pattern DONE = Pattern.compile("\\b(thats (all|it|everything)|that is (all|it|everything)|thats about it|"
            + "nothing (else|more)|no(thing)? more|im (done|good|all set|finished)|all (done|set|good)|that will be all|thatll be all|"
            + "that should (be it|do it)|thats the lot|i think thats it|done ordering|finish(ed)? (the )?order|no thats (all|it)|"
            + "no thank you|no thanks|nah thats it)\\b|^(done|finished|thats it|im done|were done|all done)$");
    static final Pattern PERSON = Pattern.compile("\\b((speak|talk) (to|with) (a |an |the |someone|somebody|real )*(person|human|someone|"
            + "somebody|staff|manager|owner|agent|operator|representative|employee|real person)|real person|human being|"
            + "operator|representative|(get|put) me through|transfer me|manager please)\\b");
    static final Pattern STATUS = Pattern.compile("\\b((is|has) my (order|food)|my order (ready|status|done)|order status|status of (my )?order|"
            + "where is my (order|food)|wheres my (order|food)|how long (until|till|for|will) (my )?(order|food)|(is it|is the order) ready|"
            + "already ordered|ordered (earlier|already|before)|checking on (my |an )?order|check (on )?my order|ready yet|"
            + "(my|the) (previous|other|last|earlier|first|second|older|old) orders?|is (order )?(number )?\\d{2,3} ready|"
            + "(about|for|on) (order )?(number )?\\d{3}|order (number )?\\d{3}|orders? (status|ready))\\b");
    static final Pattern QUESTION = Pattern.compile("^(how much|whats|what is|what are|what s|whats in|what comes|what kind|which|"
            + "do you (have|do|sell|make|serve|got)|have you got|is (the|your|it|there)|are (the|your|they)|does (the|it|your)|"
            + "can (it|you make|i get it)|how (spicy|hot|big|long)|tell me about|is it|any (vegetarian|vegan|veg)|"
            + "what (do|would) you (recommend|suggest)|what \\w+ (do you have|have you got|do you do|do you make)|"
            + "what (kinds?|types?|sorts?) of|which \\w+ do you have|what should i (get|have|order)|whats (your|the) (house|chefs?) special|"
            + "whats good|whats popular|any (recommendations?|suggestions?|specials?))\\b|\\b(recommend|recommendation|house special|"
            + "chefs special|specials|what time do you (open|close)|when do you (open|close)|are you (still )?open|how late are you|"
            + "(opening|your) hours|what are your hours)\\b");
    /** The caller is asking for food, so words that match nothing are probably a dish we don't have. */
    static final Pattern ORDERING = Pattern.compile("\\b(can i (get|have|order)|could i (get|have)|id like|i would like|i want|"
            + "ill (have|take|get)|give me|let me (get|have)|we want|well have|get me|lemme get)\\b");
    /** Cancelling the whole order: "forget it, cancel everything", "start over". */
    static final Pattern CANCEL_ALL = Pattern.compile("\\b((cancel|forget|scrap|remove|drop|clear|delete) (everything|it all|all of it|"
            + "the (whole |entire )?order|my order|the lot)|start (over|again)|forget (it|the whole thing))\\b");
    /** Wanting more after the order was placed: "can I add something", "I forgot the naan". */
    static final Pattern MORE = Pattern.compile("\\b(add|another|include|one more|more|forgot|also|as well|same order|"
            + "can i (get|have|order)|could i (get|have)|id like|i want|actually)\\b");
    /** "What are the options?" while choosing between dishes. */
    static final Pattern OPTIONS = Pattern.compile("\\b(options?|choices?|what are (they|those|them|the|my)|which ones|"
            + "difference|differ|tell me (more|about)|describe|what do you have|whats in|what is in|whats the)\\b");
    static final Pattern BYE = Pattern.compile("\\b(bye|goodbye|good bye|thats (all|it|everything)|no thanks?|no thank you|nothing( else)?|"
            + "thanks|thank you|im (good|done|fine)|all good|nope|no|nah|thatll be all|see you)\\b");
    /** "I asked for", "I told you", "I already said": what follows was already ordered, not a new item. */
    static final Pattern REMINDER = Pattern.compile("\\b(i (already )?(asked|said|told|mentioned|ordered)|i already|already (said|told|asked|ordered)|"
            + "like i said|as i said)\\b");
    /** "I don't want another biryani": nothing to add. */
    static final Pattern NOT_ANOTHER = Pattern.compile("\\b(dont|do not|didnt|did not) (want|need|order|ask for) (another|more|a second|an extra|extra)\\b");
    /** Wanting to order, without saying what yet: "can I place a new order?", "I'd like to order". */
    static final Pattern WANT_TO_ORDER = Pattern.compile("\\b((place|make|put in|start|do) (a |an |my |another )?(new )?order|"
            + "(new|another) order|take (my|an|a) order|(like|want|wanna|need|ready) to order|can i order|could i order|"
            + "order (something|some food|food|takeout|takeaway|pickup|for pickup|for collection))\\b");
    static final Pattern REPEAT = Pattern.compile("\\b(repeat|say (that|it) again|come again|pardon|sorry what|what was that|"
            + "didnt (catch|hear|get) (that|it)|one more time)\\b");
    static final Pattern ASAP = Pattern.compile("\\b(asap|as soon as (possible|you can)|right (away|now)|now|soon|whenever|"
            + "straight away|immediately|earliest|quick(ly)?|fastest)\\b");
    static final Pattern NEGATE = Pattern.compile("^(no|not|without|remove|drop|cancel|delete|minus|scrap|forget|skip|hold|lose|"
            + "take off|take out|get rid of)$");
    static final Pattern NONE = Pattern.compile("\\b(no|none|nope|nothing|no allergies|not that i know|nobody|no one|all good|"
            + "were fine|im fine|we are fine|i am fine)\\b");

    public static boolean matches(Pattern p, String text) {
        Matcher m = p.matcher(normalize(text));
        return m.find();
    }

    /** A clear yes, and no "no" in it. */
    public static boolean yes(String text) {
        String n = normalize(text);
        return YES.matcher(n).find() && !NO.matcher(n).find();
    }

    public static boolean no(String text) {
        String n = normalize(text);
        return NO.matcher(n).find() && !YES.matcher(n.replaceFirst("^no ", "")).find();
    }
}
