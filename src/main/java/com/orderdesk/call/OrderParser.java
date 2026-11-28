package com.orderdesk.call;

import com.orderdesk.menu.Menu;
import com.orderdesk.order.Cart;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Understands an order utterance from the menu's own words, in a few milliseconds: "two chicken tikka, one hot and
 * one mild, and a garlic naan", "make that three", "no lassi", "medium please" after "which spice level?". What it
 * can't account for is reported, and the call then asks the language model instead.
 */
public final class OrderParser {
    public enum Intent { ORDER, DONE, PERSON, STATUS, QUESTION, NONE }

    public record Question(List<String> itemIds, String topic, String asked) {}

    /**
     * @param unknown     runs of words that look meaningful but match nothing on the menu, such as "lamb chops"
     * @param unexplained how many meaningful words weren't accounted for
     * @param done        the caller also said that's everything ("and a naan, that's all")
     */
    public record Parse(Intent intent, List<Act> acts, List<String> unknown, int unexplained, boolean done, Question question) {
        public boolean understood() {
            return unexplained == 0;
        }
    }

    /** @param mentioned the item the caller just asked about ("how much is the butter chicken?"), for "I'll take one" */
    public record Context(List<Cart.Line> cart, Integer lastLine, Integer askedLine, String askedGroup, String mentioned) {
        public Context(List<Cart.Line> cart, Integer lastLine, Integer askedLine, String askedGroup) {
            this(cart, lastLine, askedLine, askedGroup, null);
        }

        static Context empty() {
            return new Context(List.of(), null, null, null, null);
        }
    }

    private static final Set<String> CHANGE = Set.of("make", "actually", "change", "instead", "switch", "swap", "rather", "mean", "meant", "replace");
    private static final Set<String> WITH = Set.of("with", "w", "add", "plus", "including", "on");
    private static final Set<String> NOTE_WORDS = Set.of("no", "without", "extra", "less", "light", "more", "easy", "hold");

    private enum T { ITEM, MOD, BOTH, QTY, NEG, WITH, AND, CHANGE, WORD }

    private record Span(T type, int start, int end, List<Lexicon.Entry> entries, Integer qty, String word) {}

    private final Lexicon lex;

    public OrderParser(Lexicon lex) {
        this.lex = lex;
    }

    public Parse parse(String text, Context ctx) {
        String n = Words.normalize(text);
        if (Words.PERSON.matcher(n).find()) {
            return new Parse(Intent.PERSON, List.of(), List.of(), 0, false, null);
        }
        if (Words.STATUS.matcher(n).find()) {
            return new Parse(Intent.STATUS, List.of(), List.of(), 0, false, null);
        }
        if (Words.CANCEL_ALL.matcher(n).find() && !ctx.cart().isEmpty()) {
            List<Act> all = new ArrayList<>();
            for (int i = ctx.cart().size() - 1; i >= 0; i--) {
                all.add(Act.remove(null, i));
            }
            return new Parse(Intent.ORDER, all, List.of(), 0, Words.DONE.matcher(n).find(), null);
        }
        List<String> tokens = Words.tokens(text);
        // A greeting before the order ("hi", often heard as "high", "yeah hello") isn't part of it.
        java.util.regex.Matcher cue = Words.ORDERING.matcher(n);
        if (cue.find() && cue.start() > 0) {
            List<String> before = Words.tokens(n.substring(0, cue.start()));
            boolean menuWords = false;
            for (int i = 0; i < before.size(); i++) {
                menuWords |= !lex.match(before, i).isEmpty();
            }
            if (before.size() <= 4 && !menuWords) {
                tokens = Words.tokens(n.substring(cue.start()));
            }
        }
        List<Span> spans = spans(tokens);
        // "I'll take one, medium" right after asking about the butter chicken: the butter chicken.
        if (ctx.mentioned() != null && spans.stream().noneMatch(s -> s.type == T.ITEM || s.type == T.BOTH)
                && (Words.ORDERING.matcher(n).find() || Words.YES.matcher(n).find() || spans.stream().anyMatch(s -> s.type == T.QTY))) {
            mentionItem(spans, ctx.mentioned());
        }
        boolean anyMenu = spans.stream().anyMatch(s -> s.type == T.ITEM || s.type == T.MOD || s.type == T.BOTH);
        boolean done = Words.DONE.matcher(n).find();
        if (Words.QUESTION.matcher(n).find() && !n.matches("^(can|could|may) i (get|have|order).*")) {
            List<String> ids = spans.stream().filter(s -> s.type == T.ITEM || s.type == T.BOTH)
                    .flatMap(s -> s.entries.stream()).filter(e -> e.kind() == Lexicon.Kind.ITEM).map(Lexicon.Entry::id).distinct().toList();
            List<String> unknown = ids.isEmpty() ? asked(n) : List.of();
            return new Parse(Intent.QUESTION, List.of(), unknown, 0, false, new Question(ids, topic(n), text));
        }
        if (!anyMenu) {
            Parse bare = bareEdit(spans, ctx);
            if (bare != null) {
                return bare;
            }
            // Words that match nothing aren't called dishes unless the caller was clearly ordering ("can I get the
            // lamb chops"); "the blue one from last week" is just not understood.
            List<String> unknown = Words.ORDERING.matcher(n).find() ? unknownRuns(spans) : List.of();
            int unexplained = (int) spans.stream().filter(s -> s.type == T.WORD && meaningful(s.word)).count();
            if (done) {
                return new Parse(Intent.DONE, List.of(), List.of(), 0, true, null);
            }
            return new Parse(Intent.NONE, List.of(), unknown, unexplained, false, null);
        }
        Parse built = build(spans, tokens, ctx, done);
        // A reminder ("I asked for naan") or a "not another" names things already ordered: no new lines for them.
        if (Words.REMINDER.matcher(n).find() || Words.NOT_ANOTHER.matcher(n).find()) {
            boolean notAnother = Words.NOT_ANOTHER.matcher(n).find();
            List<Act> kept = built.acts().stream().filter(a -> !(a.op == Act.Op.ADD && (notAnother
                    || a.itemId != null && inCart(ctx, a.itemId)
                    || a.itemId == null && a.options.stream().anyMatch(o -> inCart(ctx, o))))).toList();
            return new Parse(built.intent(), new ArrayList<>(kept), kept.isEmpty() ? List.of() : built.unknown(),
                    kept.isEmpty() ? 0 : built.unexplained(), built.done(), null);
        }
        return built;
    }

    /** Puts the item just asked about where the caller would have named it. */
    private static void mentionItem(List<Span> spans, String itemId) {
        Lexicon.Entry e = new Lexicon.Entry(Lexicon.Kind.ITEM, itemId, List.of(), null);
        int at = spans.size();
        for (int k = 0; k < spans.size(); k++) {
            Span s = spans.get(k);
            if (s.type == T.QTY || s.type == T.WORD && Words.number(s.word) != null) {
                at = k + 1;
                break;
            }
            if (s.type == T.MOD) {
                at = k;
                break;
            }
        }
        spans.add(at, new Span(T.ITEM, -1, -1, List.of(e), null, null));
        // A bare "one" before it now counts as a quantity.
        if (at > 0) {
            Span s = spans.get(at - 1);
            if (s.type == T.WORD && Words.number(s.word) != null) {
                spans.set(at - 1, new Span(T.QTY, s.start, s.end, null, Words.number(s.word), s.word));
            }
        }
    }

    /** "make that two", "actually three": a quantity for the line the caller was just talking about. */
    private Parse bareEdit(List<Span> spans, Context ctx) {
        boolean change = spans.stream().anyMatch(s -> s.type == T.CHANGE);
        List<Span> qtys = spans.stream().filter(s -> s.type == T.QTY && !Words.WEAK_NUMBERS.contains(s.word)).toList();
        boolean otherWords = spans.stream().anyMatch(s -> s.type == T.WORD && meaningful(s.word));
        if (change && qtys.size() == 1 && !otherWords && ctx.lastLine() != null) {
            Act a = Act.edit(null, ctx.lastLine());
            a.qty = qtys.get(0).qty;
            return new Parse(Intent.ORDER, List.of(a), List.of(), 0, false, null);
        }
        return null;
    }

    private List<Span> spans(List<String> tokens) {
        List<Span> out = new ArrayList<>();
        int i = 0;
        while (i < tokens.size()) {
            String t = tokens.get(i);
            // Multi-word negations first: "take off the lassi", "get rid of".
            if (i + 1 < tokens.size() && Words.NEGATE.matcher(t + " " + tokens.get(i + 1)).matches()) {
                out.add(new Span(T.NEG, i, i + 2, null, null, t));
                i += 2;
                continue;
            }
            if (i + 2 < tokens.size() && (t + " " + tokens.get(i + 1) + " " + tokens.get(i + 2)).equals("get rid of")) {
                out.add(new Span(T.NEG, i, i + 3, null, null, t));
                i += 3;
                continue;
            }
            List<Lexicon.Entry> m = lex.match(tokens, i);
            Integer num = Words.number(t);
            if (num != null && !m.isEmpty() && m.get(0).words().size() == 1 && Words.WEAK_NUMBERS.contains(t)) {
                m = List.of();
            }
            if (num != null && m.isEmpty()) {
                out.add(new Span(T.QTY, i, i + 1, null, num, t));
                i++;
                continue;
            }
            if (!m.isEmpty()) {
                int len = m.get(0).words().size();
                boolean item = m.stream().anyMatch(e -> e.kind() == Lexicon.Kind.ITEM);
                boolean mod = m.stream().anyMatch(e -> e.kind() == Lexicon.Kind.MODIFIER);
                out.add(new Span(item && mod ? T.BOTH : item ? T.ITEM : T.MOD, i, i + len, m, null, null));
                i += len;
                continue;
            }
            if (Words.NEGATE.matcher(t).matches()) {
                out.add(new Span(T.NEG, i, i + 1, null, null, t));
            } else if (WITH.contains(t)) {
                out.add(new Span(T.WITH, i, i + 1, null, null, t));
            } else if (t.equals("and") || t.equals("also") || t.equals("then")) {
                out.add(new Span(T.AND, i, i + 1, null, null, t));
            } else if (CHANGE.contains(t)) {
                out.add(new Span(T.CHANGE, i, i + 1, null, null, t));
            } else {
                out.add(new Span(T.WORD, i, i + 1, null, null, t));
            }
            i++;
        }
        // A weak number word only counts right before something on the menu: "a naan", but not "for Sam".
        List<Span> fixed = new ArrayList<>();
        for (int k = 0; k < out.size(); k++) {
            Span s = out.get(k);
            if (s.type == T.QTY && Words.WEAK_NUMBERS.contains(s.word)) {
                Span next = k + 1 < out.size() ? out.get(k + 1) : null;
                boolean beforeMenu = next != null && (next.type == T.ITEM || next.type == T.MOD || next.type == T.BOTH);
                if (!beforeMenu) {
                    fixed.add(new Span(T.WORD, s.start, s.end, null, null, s.word));
                    continue;
                }
            }
            fixed.add(s);
        }
        return fixed;
    }

    private Parse build(List<Span> spans, List<String> tokens, Context ctx, boolean done) {
        List<Act> acts = new ArrayList<>();
        List<String> unknown = new ArrayList<>();
        int unexplained = 0;
        Act current = null;
        Integer qty = null;
        boolean negate = false;
        boolean change = false;
        boolean with = false;
        // Choices said before their item: "a hot butter chicken".
        List<String> before = new ArrayList<>();
        // "swap the lassi for a chai": the line to replace, if another item follows.
        Act replacing = null;
        Span previous = null;
        List<String> noteWords = new ArrayList<>();
        String notePrefix = null;
        List<String> run = new ArrayList<>();

        for (int k = 0; k < spans.size(); k++) {
            Span s = spans.get(k);
            boolean runs = s.type == T.WORD && meaningful(s.word) && notePrefix == null && !NOTE_WORDS.contains(s.word);
            if (!runs && !(s.type == T.MOD && pickMod(s, current, ctx) == null) && !run.isEmpty()) {
                unknown.add(String.join(" ", run));
                run.clear();
            }
            if (runs) {
                run.add(s.word);
            }
            if (notePrefix != null && s.type != T.WORD) {
                attachNote(acts, current, ctx, notePrefix, noteWords);
                notePrefix = null;
                noteWords.clear();
            }
            switch (s.type) {
                case QTY -> qty = s.qty;
                case NEG -> {
                    negate = true;
                    if (s.word.equals("no") || s.word.equals("without") || s.word.equals("hold")) {
                        notePrefix = s.word.equals("hold") ? "no" : s.word;
                    }
                }
                case WITH -> with = true;
                case AND -> {
                    // "with chicken, medium, and raita" keeps going with choices for the same item.
                    Span next = k + 1 < spans.size() ? spans.get(k + 1) : null;
                    Act cur = current;
                    boolean moreChoices = with && cur != null && cur.itemId != null && next != null && next.type != T.ITEM
                            && next.entries != null && next.entries.stream()
                            .anyMatch(e -> e.kind() == Lexicon.Kind.MODIFIER && lex.offers(cur.itemId, e.id()));
                    if (!moreChoices) {
                        with = false;
                    }
                    negate = false;
                }
                case CHANGE -> change = true;
                case WORD -> {
                    if (NOTE_WORDS.contains(s.word) && notePrefix == null) {
                        notePrefix = s.word;
                    } else if (notePrefix != null && meaningful(s.word)) {
                        noteWords.add(s.word);
                    } else if (meaningful(s.word)) {
                        unexplained++;
                    }
                }
                case ITEM, MOD, BOTH -> {
                    notePrefix = null;
                    noteWords.clear();
                    List<String> itemIds = s.entries.stream().filter(e -> e.kind() == Lexicon.Kind.ITEM).map(Lexicon.Entry::id).distinct().toList();
                    String itemId = itemIds.isEmpty() ? null : itemIds.get(0);
                    if (itemIds.size() > 1) {
                        // Several dishes go by these words. One already on the order is the one meant for a change.
                        List<String> ordered = itemIds.stream().filter(id -> inCart(ctx, id)).toList();
                        if (ordered.size() == 1 && (negate || change)) {
                            itemId = ordered.get(0);
                            itemIds = List.of(itemId);
                        }
                    }
                    String modId = pickMod(s, current, ctx);
                    // A run of choices right before a dish belongs to it: "a medium, goat biryani".
                    int ahead = k + 1;
                    while (ahead < spans.size() && (spans.get(ahead).type == T.MOD || spans.get(ahead).type == T.AND && ahead + 1 < spans.size()
                            && spans.get(ahead + 1).type == T.MOD)) {
                        ahead++;
                    }
                    Span after = ahead < spans.size() ? spans.get(ahead) : null;
                    if (s.type == T.MOD && after != null && after.type == T.ITEM) {
                        // A choice right before an item belongs to that item: "a mild chicken tikka".
                        s.entries.stream().filter(e -> e.kind() == Lexicon.Kind.MODIFIER).map(Lexicon.Entry::id).forEach(before::add);
                        previous = s;
                        continue;
                    }
                    boolean asMod = s.type == T.MOD
                            || (s.type == T.BOTH && modId != null && current != null && qty == null
                            && (with || previous != null && (previous.type == T.MOD || previous.type == T.ITEM || previous.type == T.BOTH)));
                    if (s.type == T.MOD && modId == null) {
                        // A choice that fits nothing on the order, such as "cheese" with only a samosa, or the "lamb"
                        // of "lamb chops".
                        run.add(phrase(tokens, s));
                        unexplained++;
                    } else if (!asMod) {
                        if (negate && !inCart(ctx, itemId) && current == null) {
                            // "no rice" when there's no rice on its own: the rice choice on a line.
                            Act a = removeChoiceNamed(ctx, s.start < 0 ? List.of() : tokens.subList(s.start, s.end));
                            acts.add(a != null ? a : Act.remove(itemId, null));
                            current = null;
                        } else if (negate) {
                            acts.add(Act.remove(itemId, null));
                            current = null;
                        } else if (change && inCart(ctx, itemId) && qty != null) {
                            Act a = Act.edit(itemId, null);
                            a.qty = qty;
                            acts.add(a);
                            current = a;
                        } else if (change && inCart(ctx, itemId) && replacing == null) {
                            // "change the tikka to mild", or the first half of "swap the lassi for a chai".
                            Act a = Act.edit(itemId, null);
                            acts.add(a);
                            current = a;
                            replacing = a;
                        } else {
                            if (replacing != null && replacing.mods.isEmpty() && replacing.qty == null && replacing.note == null) {
                                replacing.op = Act.Op.REMOVE;
                                replacing = null;
                            }
                            current = Act.add(itemIds.size() > 1 ? null : itemId, qty == null ? 1 : qty);
                            current.options = itemIds.size() > 1 ? itemIds : List.of();
                            current.said = s.start < 0 ? List.of() : List.copyOf(tokens.subList(s.start, s.end));
                            List<String> fits = current.itemId != null ? List.of(current.itemId) : current.options;
                            for (String m : before) {
                                if (fits.stream().anyMatch(i -> lex.offers(i, m))) {
                                    current.mods.removeIf(x -> sameGroup(x, m));
                                    current.mods.add(m);
                                }
                            }
                            before.clear();
                            acts.add(current);
                        }
                        qty = null;
                        negate = false;
                        with = false;
                    } else {
                        Act target = current != null && (current.itemId != null ? lex.offers(current.itemId, modId)
                                : current.options.stream().anyMatch(o -> lex.offers(o, modId))) ? current : null;
                        if (negate) {
                            if (target != null && target.op == Act.Op.ADD) {
                                target.mods.remove(modId);
                            } else {
                                Act a = Act.edit(null, lineFor(ctx, modId));
                                a.removeMods.add(modId);
                                acts.add(a);
                            }
                            negate = false;
                        } else if (target != null) {
                            if (qty != null && target.op == Act.Op.ADD && single(modId)) {
                                target.splits.add(new Object[] {qty, modId});
                            } else if (!(single(modId) && hasGroup(target.mods, modId) && !change)) {
                                if (single(modId)) {
                                    target.mods.removeIf(x -> sameGroup(x, modId));
                                }
                                target.mods.add(modId);
                            }
                        } else {
                            Integer line = lineFor(ctx, modId);
                            Act a = acts.stream().filter(x -> x.op == Act.Op.EDIT && java.util.Objects.equals(x.line, line)).findFirst().orElse(null);
                            if (a == null) {
                                a = Act.edit(null, line);
                                acts.add(a);
                            }
                            if (!(single(modId) && hasGroup(a.mods, modId) && !change)) {
                                if (single(modId)) {
                                    a.mods.removeIf(x -> sameGroup(x, modId));
                                }
                                a.mods.add(modId);
                            }
                            current = a;
                        }
                        qty = null;
                    }
                }
            }
            previous = s;
        }
        if (notePrefix != null) {
            attachNote(acts, current, ctx, notePrefix, noteWords);
        }
        if (!run.isEmpty()) {
            unknown.add(String.join(" ", run));
        }
        // Choices said before an item that never came: nothing to attach them to.
        unexplained += before.isEmpty() ? 0 : 1;
        List<Act> expanded = new ArrayList<>();
        for (Act a : acts) {
            expanded.addAll(split(a));
        }
        // An edit no line could take (a choice with nothing on the order that offers it) is unexplained.
        for (Act a : expanded) {
            if (a.op == Act.Op.EDIT && a.line == null && a.itemId == null) {
                unexplained++;
            }
        }
        expanded.removeIf(a -> a.op == Act.Op.EDIT && a.line == null && a.itemId == null);
        return new Parse(expanded.isEmpty() && done ? Intent.DONE : Intent.ORDER, expanded, unknown.stream().distinct().toList(),
                unexplained, done, null);
    }

    /** "two chicken tikka, one hot and one mild" becomes one hot and one mild line. */
    private List<Act> split(Act a) {
        if (a.op != Act.Op.ADD || a.splits.isEmpty()) {
            return List.of(a);
        }
        List<Act> out = new ArrayList<>();
        int used = 0;
        for (Object[] sp : a.splits) {
            Act part = Act.add(a.itemId, (Integer) sp[0]);
            part.options = a.options;
            part.mods.addAll(a.mods);
            part.mods.removeIf(x -> sameGroup(x, (String) sp[1]));
            part.mods.add((String) sp[1]);
            part.note = a.note;
            out.add(part);
            used += (Integer) sp[0];
        }
        if (a.splits.size() == 1 && used < a.qty) {
            Act rest = Act.add(a.itemId, a.qty - used);
            rest.options = a.options;
            rest.mods.addAll(a.mods);
            rest.note = a.note;
            out.add(rest);
        }
        return out;
    }

    private void attachNote(List<Act> acts, Act current, Context ctx, String prefix, List<String> words) {
        if (words.isEmpty()) {
            return;
        }
        String note = prefix + " " + String.join(" ", words);
        if (current != null) {
            current.note = current.note == null ? note : current.note + ", " + note;
        } else if (ctx.lastLine() != null) {
            Act a = Act.edit(null, ctx.lastLine());
            a.note = note;
            acts.add(a);
        }
    }

    /** An edit removing a choice whose name shares a word with what was said, from the latest line that has it. */
    private Act removeChoiceNamed(Context ctx, List<String> said) {
        for (int i = ctx.cart().size() - 1; i >= 0; i--) {
            for (String m : ctx.cart().get(i).modifierIds()) {
                Menu.Modifier mod = lex.modifier(m);
                if (mod == null) {
                    continue;
                }
                List<String> words = Words.tokens(mod.name());
                if (said.stream().anyMatch(w -> words.stream().anyMatch(x -> Words.same(w, x)))) {
                    Act a = Act.edit(null, i);
                    a.removeMods.add(m);
                    return a;
                }
            }
        }
        return null;
    }

    /** The choice a span means: one the current item offers, else one a line on the order offers. */
    private String pickMod(Span s, Act current, Context ctx) {
        if (s.entries == null) {
            return null;
        }
        List<Lexicon.Entry> mods = s.entries.stream().filter(e -> e.kind() == Lexicon.Kind.MODIFIER).toList();
        if (mods.isEmpty()) {
            return null;
        }
        if (current != null && (current.itemId != null || !current.options.isEmpty())) {
            List<String> items = current.itemId != null ? List.of(current.itemId) : current.options;
            for (Lexicon.Entry e : mods) {
                if (items.stream().anyMatch(i -> lex.offers(i, e.id()))) {
                    return e.id();
                }
            }
        }
        for (Lexicon.Entry e : mods) {
            if (lineFor(ctx, e.id()) != null) {
                return e.id();
            }
        }
        return null;
    }

    /** The cart line a bare choice belongs to: the one just asked about, else the latest line that offers it. */
    private Integer lineFor(Context ctx, String modId) {
        Menu.Modifier m = lex.modifier(modId);
        if (m == null) {
            return null;
        }
        if (ctx.askedLine() != null && ctx.askedLine() < ctx.cart().size()
                && lex.offers(ctx.cart().get(ctx.askedLine()).itemId(), modId)) {
            return ctx.askedLine();
        }
        if (ctx.lastLine() != null && ctx.lastLine() < ctx.cart().size() && lex.offers(ctx.cart().get(ctx.lastLine()).itemId(), modId)) {
            return ctx.lastLine();
        }
        for (int i = ctx.cart().size() - 1; i >= 0; i--) {
            if (lex.offers(ctx.cart().get(i).itemId(), modId)) {
                return i;
            }
        }
        return null;
    }

    private boolean single(String modId) {
        Menu.Modifier m = lex.modifier(modId);
        return m != null && lex.group(m.groupId()).maxChoices() == 1;
    }

    private boolean sameGroup(String a, String b) {
        Menu.Modifier x = lex.modifier(a);
        Menu.Modifier y = lex.modifier(b);
        return x != null && y != null && x.groupId().equals(y.groupId());
    }

    private boolean hasGroup(List<String> mods, String modId) {
        return mods.stream().anyMatch(x -> sameGroup(x, modId));
    }

    private static boolean inCart(Context ctx, String itemId) {
        return ctx.cart().stream().anyMatch(l -> l.itemId().equals(itemId));
    }

    private static String first(Span s, Lexicon.Kind kind) {
        return s.entries.stream().filter(e -> e.kind() == kind).map(Lexicon.Entry::id).findFirst().orElse(null);
    }

    private static boolean meaningful(String w) {
        return !Words.FILLER.contains(w) && Words.number(w) == null;
    }

    private static String phrase(List<String> tokens, Span s) {
        return s.start < 0 ? "" : String.join(" ", tokens.subList(s.start, s.end));
    }

    /** Consecutive meaningful words that matched nothing, as the caller said them. */
    private static List<String> unknownRuns(List<Span> spans) {
        List<String> out = new ArrayList<>();
        List<String> run = new ArrayList<>();
        boolean afterNote = false;
        for (Span s : spans) {
            boolean word = s.type == T.WORD && meaningful(s.word) && !NOTE_WORDS.contains(s.word);
            if (s.type == T.NEG || (s.type == T.WORD && NOTE_WORDS.contains(s.word))) {
                afterNote = true;
            } else if (s.type != T.WORD) {
                afterNote = false;
            }
            if (word && !afterNote) {
                run.add(s.word);
            } else if (!run.isEmpty()) {
                out.add(String.join(" ", run));
                run.clear();
            }
        }
        if (!run.isEmpty()) {
            out.add(String.join(" ", run));
        }
        return out;
    }

    /** What "do you have lamb chops" asks about: the words after the question, without the filler. */
    private static List<String> asked(String n) {
        String rest = n.replaceFirst("^(do you (have|do|sell|make|serve|got)|have you got|is there|are there|any)\\s*", "");
        List<String> words = new ArrayList<>();
        for (String w : rest.split(" ")) {
            if (!w.isEmpty() && (!Words.FILLER.contains(w) || !words.isEmpty() && !Set.of("please", "today", "tonight").contains(w))) {
                words.add(w);
            }
        }
        while (!words.isEmpty() && Words.FILLER.contains(words.get(words.size() - 1))) {
            words.remove(words.size() - 1);
        }
        return words.isEmpty() || words.size() > 4 ? List.of() : List.of(String.join(" ", words));
    }

    private static String topic(String n) {
        if (n.matches(".*\\b(recommend\\w*|suggest\\w*|house special\\w*|chefs? special\\w*|specials|todays special|special today|speciality|specialty|signature|"
                + "best (dish|thing|seller)|whats good|what is good|most popular|famous for|known for)\\b.*")) {
            return "recommend";
        }
        if (n.matches(".*\\b(how much|price|cost|costs|charge)\\b.*")) {
            return "price";
        }
        if (n.matches(".*\\b(allerg\\w*|nuts?|peanuts?|dairy|milk|gluten|wheat|egg|eggs|soy|sesame|shellfish|contain\\w*)\\b.*")) {
            return "allergens";
        }
        if (n.matches(".*\\b(vegetarian|vegan|veg|meat)\\b.*")) {
            return "vegetarian";
        }
        if (n.matches(".*\\b(spicy|hot|heat)\\b.*")) {
            return "spice";
        }
        if (n.matches(".*\\b(open|close|closing|hours)\\b.*")) {
            return "hours";
        }
        if (n.matches(".*\\b(where|address|located|location|parking)\\b.*")) {
            return "address";
        }
        if (n.matches("^(do you (have|do|sell|make|serve|got)|have you got).*")) {
            return "have";
        }
        return "describe";
    }
}
