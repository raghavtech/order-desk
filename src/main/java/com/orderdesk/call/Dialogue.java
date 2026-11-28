package com.orderdesk.call;

import com.orderdesk.menu.Allergens;
import com.orderdesk.menu.Menu;
import com.orderdesk.order.Cart;
import com.orderdesk.order.Order;
import com.orderdesk.order.Quote;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * The phone conversation. Code owns every step: what to ask next, what to read back, and when to place the order or
 * fetch a person. The parser, and sometimes the language model, only turn words into cart changes; the cart
 * validator decides what's valid; and every fact the assistant says (prices, times, order numbers) comes from data.
 */
public class Dialogue {
    public enum Effect { NONE, PLACED, HANDOFF, END }

    /**
     * @param path how the caller's words were understood: "rules", "model", or "none"
     * @param trace what was understood and decided, for the call record
     */
    public record Reply(String text, Effect effect, String path, List<String> trace, long modelMillis) {}

    private final Shop shop;
    private final Phrases say;
    private final OrderParser parser;

    public Dialogue(Shop shop, Phrases phrases) {
        this.shop = shop;
        this.say = phrases;
        this.parser = new OrderParser(shop.lexicon());
    }

    public String greet(Conversation c) {
        if (c.callerPhone != null) {
            shop.customerName(c.callerPhone).ifPresent(n -> c.suggestedName = n);
        }
        return said(c, say.greeting(shop.name(), shop.recording()));
    }

    private final ThreadLocal<List<String>> trace = ThreadLocal.withInitial(ArrayList::new);
    private final ThreadLocal<String[]> path = ThreadLocal.withInitial(() -> new String[] {"none"});
    private final ThreadLocal<long[]> modelMillis = ThreadLocal.withInitial(() -> new long[] {0});

    public Reply handle(Conversation c, String text) {
        trace.get().clear();
        path.get()[0] = "none";
        modelMillis.get()[0] = 0;
        Effect[] effect = {Effect.NONE};
        String reply = route(c, text == null ? "" : text.trim(), effect);
        return new Reply(said(c, reply), effect[0], path.get()[0], List.copyOf(trace.get()), modelMillis.get()[0]);
    }

    private String route(Conversation c, String text, Effect[] effect) {
        if (c.stage == Conversation.Stage.ENDED) {
            return "";
        }
        if (c.stage == Conversation.Stage.HANDOFF) {
            return say.handoffWaiting();
        }
        String n = Words.normalize(text);
        if (n.isEmpty()) {
            return miss(c, effect, List.of());
        }
        if (Words.PERSON.matcher(n).find()) {
            return handoff(c, "The caller asked for a person.", effect);
        }
        if (Words.REPEAT.matcher(n).find() && c.lastSaid != null && n.split(" ").length <= 5) {
            path.get()[0] = "rules";
            return c.lastSaid;
        }
        return switch (c.stage) {
            case ORDERING -> ordering(c, text, effect);
            case NAME -> name(c, text, effect);
            case PHONE -> phone(c, text, effect);
            case PHONE_NUMBER -> phoneNumber(c, text, effect);
            case ALLERGY -> allergy(c, text, effect);
            case TIME -> time(c, text, effect);
            case READBACK -> readBackAnswer(c, text, effect);
            case PLACED -> afterPlaced(c, text, effect);
            case STATUS_NUMBER -> statusNumber(c, text, effect);
            default -> "";
        };
    }

    // ---- Taking the order ----

    private String ordering(Conversation c, String text, Effect[] effect) {
        text = pickupTime(c, text);
        OrderParser.Parse p = parser.parse(text, context(c));
        if (c.talkingStatus && p.acts().isEmpty() && numberIn(text) != null) {
            // "I'm asking about 103", right after a status answer.
            return status(c, text, effect);
        }
        c.talkingStatus = false;
        if (p.acts().isEmpty() && Words.WANT_TO_ORDER.matcher(Words.normalize(text)).find()) {
            path.get()[0] = "rules";
            c.misses = 0;
            trace("wants to order");
            return say.ofCourse();
        }
        String said = Words.normalize(text);
        if (p.acts().isEmpty() && !c.cart.isEmpty()
                && (Words.REMINDER.matcher(said).find() || Words.NOT_ANOTHER.matcher(said).find())) {
            // "I asked for naan, I don't want another biryani": confirm what's on the order.
            path.get()[0] = "rules";
            trace("reminder: nothing to change");
            return say.haveThat(c.cart.stream().map(this::describe).toList());
        }
        trace("parsed: " + p.intent() + " " + names(p.acts()) + (p.unknown().isEmpty() ? "" : " unknown " + p.unknown()));
        OrderParser.Intent intent = p.intent();
        List<Act> acts = p.acts();
        List<String> unknown = p.unknown();
        boolean done = p.done() || intent == OrderParser.Intent.DONE;
        path.get()[0] = "rules";
        if (c.choosing != null && p.acts().stream().noneMatch(a -> a.op == Act.Op.ADD && a.itemId != null)
                && Words.OPTIONS.matcher(Words.normalize(text)).find()) {
            path.get()[0] = "rules";
            trace("describing the options");
            return say.listDishes("", c.choosing.options.stream().map(id -> {
                Menu.Item i = shop.lexicon().item(id);
                String b = brief(i.description());
                return dishWithPrice(id) + (b.isEmpty() ? "" : ", " + b);
            }).toList());
        }
        boolean pickingByPosition = c.choosing != null && ORDINAL.matcher(Words.normalize(text)).find();
        if (needsModel(p) && !pickingByPosition) {
            Optional<OrderAgent.Understood> m = shop.askModel(c, text);
            if (m.isPresent()) {
                OrderAgent.Understood u = m.get();
                path.get()[0] = "model";
                modelMillis.get()[0] = u.millis();
                trace("model (" + u.millis() + " ms): " + u.intent() + " " + names(u.acts()) + (u.unknown().isEmpty() ? "" : " unknown " + u.unknown()));
                boolean parserActed = !p.acts().isEmpty() && p.intent() == OrderParser.Intent.ORDER;
                boolean modelOrders = u.intent() == OrderParser.Intent.ORDER || u.intent() == OrderParser.Intent.DONE;
                if (parserActed && !modelOrders) {
                    // The parser found real changes in the caller's words; a different reading by the model doesn't win.
                    trace("kept the parser's reading");
                } else if (u.intent() != OrderParser.Intent.NONE || !u.acts().isEmpty()) {
                    intent = u.intent();
                    acts = merge(u.acts(), p.acts());
                    unknown = u.unknown();
                    done = u.intent() == OrderParser.Intent.DONE || done && u.acts().isEmpty();
                    if (acts.size() > u.acts().size()) {
                        trace("kept from the parser: " + names(acts.subList(u.acts().size(), acts.size())));
                    }
                }
            }
        }
        switch (intent) {
            case PERSON -> {
                return handoff(c, "The caller asked for a person.", effect);
            }
            case STATUS -> {
                return status(c, text, effect);
            }
            case QUESTION -> {
                OrderParser.Question q = p.question() != null ? p.question() : new OrderParser.Question(List.of(), "describe", text);
                String a = answer(c, q, unknown);
                return a.endsWith("?") ? a : a + " " + (c.cart.isEmpty() ? say.whatToOrder() : say.anythingElse());
            }
            default -> { }
        }
        acts = new ArrayList<>(acts);
        String which = choose(c, acts, text);
        acts = acts.stream().filter(a -> !(a.op == Act.Op.ADD && a.itemId == null)).toList();
        if (which != null && acts.isEmpty()) {
            c.misses = 0;
            return which;
        }
        CartEdit.Result r = CartEdit.apply(shop.lexicon(), c.cart, acts, c.lastLine);
        c.mentioned = null;
        c.lastLine = r.lastLine() < 0 ? null : r.lastLine();
        // The lines themselves, since fixing problems may remove some and shift the rest.
        List<Cart.Line> touched = r.touched().stream().map(c.cart::get).toList();
        boolean changed = !r.touched().isEmpty() || !r.removedNames().isEmpty();
        StringBuilder out = new StringBuilder();
        if (!changed && !done) {
            return miss(c, effect, unknown);
        }
        c.misses = 0;
        if (!unknown.isEmpty()) {
            out.append(say.notOnMenu(unknown)).append(' ');
        }
        if (!r.removedNames().isEmpty()) {
            out.append(say.removed(r.removedNames().stream().map(Dialogue::lower).toList())).append(' ');
        }
        String problem = fixProblems(c, out);
        if (which != null) {
            // Which dish comes first; any missing choice on the other lines is asked after.
            List<Cart.Line> done1 = touched.stream().filter(l -> c.cart.stream().anyMatch(x -> x == l)).toList();
            if (!done1.isEmpty()) {
                out.append(say.added(done1.stream().map(this::describe).toList())).append(' ');
            }
            return out.append(which).toString().trim();
        }
        if (problem != null) {
            // Say what was added (other than the line the question is about), then ask.
            Cart.Line asked = c.askedLine != null && c.askedLine < c.cart.size() ? c.cart.get(c.askedLine) : null;
            List<Cart.Line> others = touched.stream().filter(l -> l != asked && c.cart.stream().anyMatch(x -> x == l)).toList();
            if (!others.isEmpty()) {
                out.append(say.added(others.stream().map(this::describe).toList())).append(' ');
            }
            return out.append(problem).toString().trim();
        }
        List<Cart.Line> still = touched.stream().filter(l -> c.cart.stream().anyMatch(x -> x == l)).toList();
        if (!still.isEmpty()) {
            out.append(say.added(still.stream().map(this::describe).toList())).append(' ');
        }
        if (done || c.revising) {
            if (c.cart.isEmpty()) {
                effect[0] = Effect.END;
                c.stage = Conversation.Stage.ENDED;
                return out.append(say.goodbyeNoOrder(shop.name())).toString().trim();
            }
            if (done) {
                return out.append(next(c)).toString().trim();
            }
        }
        return out.append(c.cart.isEmpty() ? say.whatToOrder() : say.anythingElse()).toString().trim();
    }

    /**
     * The model's reading, plus anything the parser added that the model left out. A small model sometimes drops an
     * item ("two garlic naan and a mango lassi" coming back without the lassi). A parser item is kept only if no item
     * the model added shares a word with it, so the model's "garlic naan" still replaces the parser's guess of plain
     * naan for "naans, garlic ones".
     */
    private List<Act> merge(List<Act> model, List<Act> parser) {
        // Choices the parser heard for a dish stay on it, even if the model's reading left them out.
        for (Act m : model) {
            if (m.op != Act.Op.ADD || m.itemId == null) {
                continue;
            }
            parser.stream().filter(p -> p.op == Act.Op.ADD && m.itemId.equals(p.itemId)).findFirst().ifPresent(p -> {
                for (String mod : p.mods) {
                    if (!m.mods.contains(mod)) {
                        m.mods.add(mod);
                    }
                }
            });
        }
        List<Act> out = new ArrayList<>(model);
        for (Act p : parser) {
            if (p.op != Act.Op.ADD || p.said.isEmpty()) {
                continue;
            }
            boolean covered = model.stream().filter(m -> m.op == Act.Op.ADD).anyMatch(m -> m.itemId.equals(p.itemId)
                    || nameWords(m.itemId).stream().anyMatch(w -> p.said.stream().anyMatch(s -> Words.same(s, w))));
            if (!covered) {
                out.add(p);
            }
        }
        return out;
    }

    private List<String> nameWords(String itemId) {
        Menu.Item item = shop.lexicon().item(itemId);
        if (item == null) {
            return List.of();
        }
        List<String> words = new ArrayList<>(Words.tokens(item.name()));
        item.aliases().forEach(a -> words.addAll(Words.tokens(a)));
        words.removeIf(w -> Words.FILLER.contains(w) || w.length() < 3);
        return words;
    }

    private static final java.util.regex.Pattern ORDINAL = java.util.regex.Pattern.compile(
            "\\b(first|1st|second|2nd|third|3rd|last|top|former|latter)\\b");

    /**
     * Settles which dish the caller means. An add that names the dish being chosen (or "the first one") takes its
     * place, keeping the quantity and choices said before; a new ambiguous add becomes the next question. Returns
     * that question, or null when nothing is waiting on a choice.
     */
    private String choose(Conversation c, List<Act> acts, String text) {
        Act pending = c.choosing;
        if (pending != null) {
            Act picked = acts.stream().filter(a -> a.op == Act.Op.ADD && a.itemId != null && pending.options.contains(a.itemId)).findFirst().orElse(null);
            String n = Words.normalize(text);
            java.util.regex.Matcher m = ORDINAL.matcher(n);
            if (picked == null && m.find()) {
                String w = m.group(1);
                int i = switch (w) {
                    case "first", "1st", "top", "former" -> 0;
                    case "second", "2nd" -> 1;
                    case "third", "3rd" -> 2;
                    default -> pending.options.size() - 1;
                };
                if (i < pending.options.size()) {
                    picked = Act.add(pending.options.get(i), 1);
                    picked.qty = null;
                    acts.add(picked);
                }
            }
            if (picked != null) {
                if (picked.qty == null || picked.qty == 1) {
                    picked.qty = pending.qty;
                }
                for (String mod : pending.mods) {
                    if (!picked.mods.contains(mod)) {
                        picked.mods.add(mod);
                    }
                }
                if (picked.note == null) {
                    picked.note = pending.note;
                }
                c.choosing = null;
                trace("chose: " + shop.lexicon().item(picked.itemId).name());
            }
        }
        Act ambiguous = acts.stream().filter(a -> a.op == Act.Op.ADD && a.itemId == null && !a.options.isEmpty()).findFirst().orElse(null);
        if (ambiguous != null) {
            c.choosing = ambiguous;
        }
        if (c.choosing == null) {
            return null;
        }
        Act a = c.choosing;
        String said = a.said.isEmpty() ? "one" : String.join(" ", a.said);
        trace("which dish: " + said + " → " + a.options.stream().map(o -> shop.lexicon().item(o).name()).toList());
        return say.whichDish(said, a.options.stream().map(this::dishWithPrice).toList());
    }

    private String dishWithPrice(String itemId) {
        Menu.Item i = shop.lexicon().item(itemId);
        return lower(i.name()) + ", " + shop.money(i.priceCents());
    }

    private static final java.util.regex.Pattern TIME_WORDS = java.util.regex.Pattern.compile(
            "(?i)\\b(as soon as (possible|you can)|asap|right away|for (\\d{1,2}(:\\d{2})? ?(am|pm|a\\.m\\.|p\\.m\\.)?|"
            + "(half past|quarter (past|to)) \\w+)|in (an hour|half an hour|\\d+ minutes))\\b");

    /**
     * A pickup time said while ordering ("as soon as possible", "for 7:30") is kept, so it isn't asked again, and
     * taken out of what the parser sees.
     */
    private String pickupTime(Conversation c, String text) {
        java.util.regex.Matcher m = TIME_WORDS.matcher(text);
        if (!m.find()) {
            return text;
        }
        String phrase = m.group();
        Long t = Spoken.time(phrase, shop.now(), shop.zone());
        if (t != null) {
            c.requestedAt = t;
        } else if (Words.ASAP.matcher(Words.normalize(phrase)).find()) {
            c.requestedAt = null;
        } else {
            return text;
        }
        c.timeAsked = true;
        trace("pickup time: " + (t == null ? "as soon as possible" : say.time(t, shop.zone())));
        return (text.substring(0, m.start()) + " " + text.substring(m.end())).trim();
    }

    /** The language model is asked when the parser couldn't account for the words, or understood nothing. */
    private static boolean needsModel(OrderParser.Parse p) {
        return switch (p.intent()) {
            case PERSON, STATUS, DONE -> false;
            case QUESTION -> p.question() != null && p.question().itemIds().isEmpty() && !p.unknown().isEmpty()
                    && !p.question().topic().equals("have");
            default -> !p.understood() || p.acts().isEmpty();
        };
    }

    /**
     * Fixes what the cart validator objects to: sold-out things come off the order with an apology, and a missing
     * choice becomes the next question. Returns that question, or null when the cart is fine.
     */
    private String fixProblems(Conversation c, StringBuilder out) {
        c.askedLine = null;
        c.askedGroup = null;
        for (int round = 0; round < 10; round++) {
            Cart.Priced priced = shop.price(c.cart, c.allergyNote, c.requestedAt);
            if (priced.problems().isEmpty()) {
                return null;
            }
            Cart.Problem pr = priced.problems().get(0);
            trace("problem: " + pr.code() + " line " + pr.line());
            if (pr.line() < 0 || pr.line() >= c.cart.size()) {
                return null;
            }
            Cart.Line line = c.cart.get(pr.line());
            Menu.Item item = shop.lexicon().item(line.itemId());
            String itemName = item == null ? "item" : lower(item.name());
            switch (pr.code()) {
                case "ITEM_UNAVAILABLE", "UNKNOWN_ITEM" -> {
                    c.cart.remove((int) pr.line());
                    out.append(say.soldOut(itemName)).append(' ');
                }
                case "NOT_SERVED_NOW" -> {
                    c.cart.remove((int) pr.line());
                    out.append(say.notNow(itemName)).append(' ');
                }
                case "MODIFIER_UNAVAILABLE", "UNKNOWN_MODIFIER" -> {
                    List<String> keep = new ArrayList<>();
                    for (String m : line.modifierIds()) {
                        Menu.Modifier mod = shop.lexicon().modifier(m);
                        if (mod != null && mod.available() && shop.lexicon().offers(line.itemId(), m)) {
                            keep.add(m);
                        } else if (mod != null) {
                            out.append(say.choiceSoldOut(lower(mod.name()))).append(' ');
                        }
                    }
                    c.cart.set(pr.line(), new Cart.Line(line.itemId(), line.qty(), keep, line.note()));
                }
                case "MISSING_CHOICE", "TOO_MANY_CHOICES" -> {
                    Menu.ModifierGroup g = shop.lexicon().group(pr.groupId());
                    c.askedLine = pr.line();
                    c.askedGroup = pr.groupId();
                    c.lastLine = pr.line();
                    List<String> options = g.modifiers().stream().filter(Menu.Modifier::available).map(m -> lower(m.name())).toList();
                    if (pr.code().equals("TOO_MANY_CHOICES")) {
                        List<String> keep = line.modifierIds().stream().filter(m -> !shop.lexicon().modifier(m).groupId().equals(g.id())).toList();
                        c.cart.set(pr.line(), new Cart.Line(line.itemId(), line.qty(), keep, line.note()));
                        return say.tooMany(g.name(), itemName, g.maxChoices()) + " " + Phrases.capitalize(Phrases.or(options)) + ".";
                    }
                    String which = c.cart.stream().filter(l -> l.itemId().equals(line.itemId())).count() > 1
                            ? line.qty() + " " + itemName + (line.modifierIds().isEmpty() ? "" : " " + choices(line)) : itemName;
                    return say.whichChoice(g.name(), which, options, g.maxChoices() > 1, g.minChoices());
                }
                case "BAD_QTY" -> c.cart.set(pr.line(), new Cart.Line(line.itemId(), Math.max(1, Math.min(99, line.qty())), line.modifierIds(), line.note()));
                default -> {
                    return null;
                }
            }
        }
        return null;
    }

    /** The next thing to ask once the caller has said that's everything. */
    private String next(Conversation c) {
        if (c.name == null) {
            c.stage = Conversation.Stage.NAME;
            return c.suggestedName != null ? say.confirmName(c.suggestedName) : say.askName();
        }
        if (!c.phoneSettled) {
            if (c.callerPhone != null) {
                c.stage = Conversation.Stage.PHONE;
                return say.askPhoneSame(Spoken.lastFour(c.callerPhone));
            }
            c.stage = Conversation.Stage.PHONE_NUMBER;
            return say.askPhone();
        }
        if (!c.allergyAsked) {
            c.stage = Conversation.Stage.ALLERGY;
            return say.askAllergy();
        }
        if (!c.timeAsked) {
            c.stage = Conversation.Stage.TIME;
            return say.askTime();
        }
        return readBack(c);
    }

    /** Food mentioned while answering a detail ("oh, and a lassi") goes on the order, and the question is asked again. */
    private String foodDuringDetails(Conversation c, String text, Effect[] effect) {
        OrderParser.Parse p = parser.parse(text, context(c));
        if (p.intent() == OrderParser.Intent.ORDER && !p.acts().isEmpty() && p.acts().stream().anyMatch(a -> a.op == Act.Op.ADD || a.op == Act.Op.REMOVE)) {
            Conversation.Stage stage = c.stage;
            c.stage = Conversation.Stage.ORDERING;
            String r = ordering(c, text, effect);
            if (c.stage == Conversation.Stage.ORDERING && c.askedLine == null && !c.cart.isEmpty()) {
                c.stage = stage;
                return r.replace(say.anythingElse(), "").trim() + " " + ask(c);
            }
            return r;
        }
        return null;
    }

    private String ask(Conversation c) {
        return switch (c.stage) {
            case NAME -> say.askName();
            case PHONE -> say.askPhoneSame(Spoken.lastFour(c.callerPhone));
            case PHONE_NUMBER -> say.askPhone();
            case ALLERGY -> say.askAllergy();
            case TIME -> say.askTime();
            case READBACK -> say.readBackAgain();
            default -> say.anythingElse();
        };
    }

    private String name(Conversation c, String text, Effect[] effect) {
        String food = foodDuringDetails(c, text, effect);
        if (food != null) {
            return food;
        }
        path.get()[0] = "rules";
        if (c.suggestedName != null && Words.yes(text)) {
            c.name = c.suggestedName;
        } else if (c.suggestedName != null && Words.no(text) && Spoken.name(text) == null) {
            c.suggestedName = null;
            return say.askName();
        } else {
            String n = Spoken.name(text);
            if (n == null) {
                return miss(c, effect, List.of());
            }
            c.name = n;
        }
        c.misses = 0;
        trace("name: " + c.name);
        return next(c);
    }

    private String phone(Conversation c, String text, Effect[] effect) {
        path.get()[0] = "rules";
        String digits = Spoken.digits(text);
        if (digits.length() >= 7) {
            return phoneNumber(c, text, effect);
        }
        if (Words.yes(text)) {
            c.phone = c.callerPhone;
            c.phoneSettled = true;
            c.misses = 0;
            return next(c);
        }
        if (Words.no(text)) {
            c.stage = Conversation.Stage.PHONE_NUMBER;
            return say.askPhone();
        }
        return miss(c, effect, List.of());
    }

    private String phoneNumber(Conversation c, String text, Effect[] effect) {
        path.get()[0] = "rules";
        String digits = Spoken.digits(text);
        if (digits.length() < 10 || digits.length() > 15) {
            c.misses++;
            if (c.misses >= 3) {
                return handoff(c, "Couldn't get a phone number.", effect);
            }
            return say.badPhone();
        }
        c.phone = digits;
        c.phoneSettled = true;
        c.misses = 0;
        trace("phone: " + digits);
        return next(c);
    }

    private String allergy(Conversation c, String text, Effect[] effect) {
        path.get()[0] = "rules";
        String n = Words.normalize(text);
        c.allergyAsked = true;
        c.misses = 0;
        if (Words.NONE.matcher(n).find() && Allergens.mentionedIn(text).isEmpty() && !n.contains("allergic")) {
            c.allergyNote = "";
        } else {
            String note = text.trim().replaceAll("(?i)^(yes|yeah|yep)[,.]?\\s*", "").replaceAll("[.]+$", "");
            c.allergyNote = note.length() > 300 ? note.substring(0, 300) : note;
            trace("allergy: " + c.allergyNote);
        }
        return next(c);
    }

    private String time(Conversation c, String text, Effect[] effect) {
        path.get()[0] = "rules";
        String n = Words.normalize(text);
        Long t = Spoken.time(text, shop.now(), shop.zone());
        if (t != null) {
            c.requestedAt = t;
        } else if (Words.ASAP.matcher(n).find() || Words.yes(text)) {
            c.requestedAt = null;
        } else {
            String food = foodDuringDetails(c, text, effect);
            if (food != null) {
                return food;
            }
            c.misses++;
            if (c.misses >= 3) {
                return handoff(c, "Couldn't agree a pickup time.", effect);
            }
            return say.badTime();
        }
        c.timeAsked = true;
        c.misses = 0;
        return next(c);
    }

    private String readBack(Conversation c) {
        c.stage = Conversation.Stage.READBACK;
        c.revising = false;
        Cart.Priced priced = shop.price(c.cart, c.allergyNote, c.requestedAt);
        Quote q = shop.quote(priced.lines(), c.requestedAt);
        c.promisedAt = q.promisedAt();
        String prefix = "";
        if (c.requestedAt != null && Boolean.FALSE.equals(q.requestedFits())) {
            prefix = q.message() + " ";
            c.requestedAt = q.promisedAt();
        }
        List<String> lines = c.cart.stream().map(this::describe).toList();
        List<String> warnings = priced.warnings().stream().map(Cart.AllergyWarning::message).distinct().toList();
        trace("read back: total " + priced.totalCents() + ", ready " + say.time(q.promisedAt(), shop.zone()));
        return prefix + say.readBack(lines, c.allergyNote, warnings, shop.money(priced.totalCents()),
                say.time(q.promisedAt(), shop.zone()), c.requestedAt == null);
    }

    private String readBackAnswer(Conversation c, String text, Effect[] effect) {
        path.get()[0] = "rules";
        if (Words.yes(text)) {
            return place(c, effect);
        }
        Long t = Spoken.time(text, shop.now(), shop.zone());
        if (t != null) {
            c.requestedAt = t;
            return readBack(c);
        }
        OrderParser.Parse p = parser.parse(text, context(c));
        if (p.intent() == OrderParser.Intent.ORDER && !p.acts().isEmpty()) {
            c.stage = Conversation.Stage.ORDERING;
            c.revising = true;
            String r = ordering(c, text, effect);
            if (c.askedLine == null && c.stage == Conversation.Stage.ORDERING) {
                return r.replace(say.anythingElse(), "").trim() + " " + readBack(c);
            }
            return r;
        }
        if (Words.no(text)) {
            c.stage = Conversation.Stage.ORDERING;
            c.revising = true;
            return say.whatToChange();
        }
        return miss(c, effect, List.of());
    }

    private String place(Conversation c, Effect[] effect) {
        if (c.amending && c.orderId != null) {
            List<Cart.Line> before = placedLines.getOrDefault(c, List.of());
            List<Cart.Line> added = c.cart.stream().filter(l -> before.stream().noneMatch(b -> b.equals(l))).toList();
            int oldNumber = c.orderNumber;
            Order o;
            try {
                o = shop.amend(c, added);
            } catch (RuntimeException e) {
                trace("couldn't amend: " + e.getMessage());
                return handoff(c, "Couldn't add to the order: " + e.getMessage(), effect);
            }
            c.amending = false;
            c.stage = Conversation.Stage.PLACED;
            effect[0] = Effect.PLACED;
            if (o.number() != oldNumber) {
                c.orderId = o.id();
                c.orderNumber = o.number();
                c.cart.clear();
                c.cart.addAll(added);
                trace("separate order: #" + o.number());
                return say.separateOrder(oldNumber, o.number(), say.time(o.promisedAt(), shop.zone()));
            }
            trace("amended: #" + o.number());
            return say.amended(o.number(), say.time(o.promisedAt(), shop.zone()));
        }
        Order o;
        try {
            o = shop.place(c);
        } catch (RuntimeException e) {
            trace("couldn't place: " + e.getMessage());
            return handoff(c, "The order couldn't be placed: " + e.getMessage(), effect);
        }
        c.orderId = o.id();
        c.orderNumber = o.number();
        c.promisedAt = o.promisedAt();
        c.stage = Conversation.Stage.PLACED;
        effect[0] = Effect.PLACED;
        trace("placed: #" + o.number());
        return say.placed(o.number(), say.time(o.promisedAt(), shop.zone()));
    }

    private String afterPlaced(Conversation c, String text, Effect[] effect) {
        path.get()[0] = "rules";
        OrderParser.Parse p = parser.parse(text, OrderParser.Context.empty());
        if (p.intent() == OrderParser.Intent.STATUS || c.talkingStatus && numberIn(text) != null) {
            return status(c, text, effect);
        }
        if (p.intent() == OrderParser.Intent.QUESTION) {
            String a = answer(c, p.question(), p.unknown());
            return a.endsWith("?") ? a : a + " " + say.anythingElse();
        }
        String n = Words.normalize(text);
        if (p.intent() == OrderParser.Intent.ORDER && !p.acts().isEmpty()) {
            // More for the same order: added to it, then read back again.
            startAmending(c);
            return ordering(c, text, effect);
        }
        if (Words.MORE.matcher(n).find() && !Words.no(text)) {
            startAmending(c);
            return say.whatToAdd(c.orderNumber);
        }
        if (Words.BYE.matcher(n).find() || Words.no(text) || p.intent() == OrderParser.Intent.DONE) {
            effect[0] = Effect.END;
            c.stage = Conversation.Stage.ENDED;
            return say.goodbye(shop.name());
        }
        c.misses++;
        if (c.misses >= 2) {
            effect[0] = Effect.END;
            c.stage = Conversation.Stage.ENDED;
            return say.goodbye(shop.name());
        }
        return say.anythingElseHelp();
    }

    /** Lines on the cart when amending began, so only the new ones go in a separate order if need be. */
    private final java.util.Map<Conversation, List<Cart.Line>> placedLines = java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    private void startAmending(Conversation c) {
        c.amending = true;
        c.stage = Conversation.Stage.ORDERING;
        c.revising = false;
        placedLines.put(c, List.copyOf(c.cart));
    }

    // ---- Status, questions, handoff ----

    private static final java.util.regex.Pattern ORDER_NUMBER = java.util.regex.Pattern.compile("\\b(\\d{3})\\b");

    /** An order number in what was said: "103", "order one oh three". */
    static Integer numberIn(String text) {
        java.util.regex.Matcher m = ORDER_NUMBER.matcher(text);
        if (m.find()) {
            return Integer.parseInt(m.group(1));
        }
        String d = Spoken.digits(text);
        return d.length() == 3 ? Integer.parseInt(d) : null;
    }

    /**
     * An order's status. A number in the question picks that order; otherwise the caller's orders today: one is
     * described, several are summed up. Only the number, state and time are said, never names or items.
     */
    private String status(Conversation c, String text, Effect[] effect) {
        path.get()[0] = "rules";
        c.talkingStatus = true;
        Integer asked = numberIn(text);
        if (asked != null) {
            Optional<Order> o = shop.orderNumber(asked);
            if (o.isEmpty()) {
                return say.noOrderNumber(asked) + " " + say.anythingElse();
            }
            return describeStatus(o) + " " + say.anythingElse();
        }
        if (c.orderNumber != null) {
            return describeStatus(shop.orderNumber(c.orderNumber)) + " " + say.anythingElse();
        }
        if (c.callerPhone != null) {
            List<Order> mine = shop.ordersFor(c.callerPhone).stream()
                    .filter(o -> o.state() != Order.State.PICKED_UP && o.state() != Order.State.CANCELLED).toList();
            if (mine.size() == 1) {
                return describeStatus(Optional.of(mine.get(0))) + " " + say.anythingElse();
            }
            if (mine.size() > 1) {
                List<Order> oldestFirst = new ArrayList<>(mine);
                oldestFirst.sort(java.util.Comparator.comparingInt(Order::number));
                boolean allReady = oldestFirst.stream().allMatch(o -> o.state() == Order.State.READY);
                trace("status: " + oldestFirst.size() + " orders today");
                return say.statusMany(oldestFirst.stream().map(o -> new int[] {o.number()}).toList(),
                        oldestFirst.stream().map(o -> say.status(o.number(), o.state().name(), say.time(o.promisedAt(), shop.zone()))).toList(),
                        allReady) + " " + say.anythingElse();
            }
        }
        c.stage = Conversation.Stage.STATUS_NUMBER;
        return say.askOrderNumber();
    }

    private String statusNumber(Conversation c, String text, Effect[] effect) {
        path.get()[0] = "rules";
        String d = Spoken.digits(text);
        if (d.isEmpty() || d.length() > 3) {
            return miss(c, effect, List.of());
        }
        Optional<Order> o = shop.orderNumber(Integer.parseInt(d));
        if (o.isEmpty()) {
            return handoff(c, "Couldn't find order " + d + ".", effect, say.noSuchOrder());
        }
        c.talkingStatus = true;
        c.stage = c.cart.isEmpty() ? Conversation.Stage.ORDERING : Conversation.Stage.ORDERING;
        return describeStatus(o) + " " + say.anythingElse();
    }

    private String describeStatus(Optional<Order> o) {
        if (o.isEmpty()) {
            return say.noSuchOrder();
        }
        Order x = o.get();
        trace("status: #" + x.number() + " " + x.state());
        return say.status(x.number(), x.state().name(), say.time(x.promisedAt(), shop.zone()));
    }

    private String answer(Conversation c, OrderParser.Question q, List<String> unknown) {
        path.get()[0] = "rules";
        Menu.Item item = q.itemIds().isEmpty() ? null : shop.lexicon().item(q.itemIds().get(0));
        c.mentioned = item == null ? null : item.id();
        trace("question: " + q.topic() + (item == null ? "" : " about " + item.name()));
        if (q.topic().equals("address")) {
            return say.address(shop.address());
        }
        if (q.topic().equals("hours")) {
            return say.notSure();
        }
        if (q.topic().equals("recommend")) {
            List<Menu.Item> specials = shop.lexicon().menu.items().stream().filter(Menu.Item::available)
                    .filter(i -> i.tags().contains("house_special")).limit(4).toList();
            if (specials.isEmpty()) {
                specials = shop.lexicon().menu.items().stream().filter(Menu.Item::available).filter(i -> i.tags().contains("popular")).limit(3).toList();
            }
            c.mentioned = specials.size() == 1 ? specials.get(0).id() : null;
            return say.recommend(specials.stream().map(i -> {
                String b = brief(i.description());
                return lower(i.name()) + (b.isEmpty() ? "" : ", " + b);
            }).toList());
        }
        if (q.itemIds().size() > 1) {
            // "What biryanis do you have?": the choices, and the caller's next words settle which.
            Act a = Act.add(null, 1);
            a.options = q.itemIds();
            a.said = List.of();
            c.choosing = a;
            return say.listDishes("", q.itemIds().stream().map(this::dishWithPrice).toList());
        }
        if (item == null && q.topic().equals("vegetarian")) {
            return say.vegetarianDishes(shop.lexicon().menu.items().stream().filter(Menu.Item::available)
                    .filter(i -> i.tags().contains("vegetarian") || i.tags().contains("vegan"))
                    .map(i -> lower(i.name())).limit(8).toList());
        }
        if (item == null) {
            return unknown.isEmpty() ? say.notSure() : say.notOnMenu(unknown);
        }
        String name = lower(item.name());
        if (!item.available()) {
            return say.soldOut(name);
        }
        return switch (q.topic()) {
            case "price" -> say.price(name, shop.money(item.priceCents()));
            case "allergens" -> say.contains(name, item.allergens().stream().map(a -> lower(Allergens.NAMES.getOrDefault(a, a))).toList());
            case "vegetarian" -> say.vegetarian(name, item.tags().contains("vegetarian"), item.tags().contains("vegan"));
            case "spice" -> say.spice(name, item.tags().contains("spicy"),
                    item.groupIds().stream().anyMatch(g -> shop.lexicon().group(g) != null && shop.lexicon().group(g).name().toLowerCase().contains("spice")));
            case "have" -> say.haveIt(name, shop.money(item.priceCents()));
            default -> say.describe(name, item.description(), shop.money(item.priceCents()));
        };
    }

    /**
     * A description short enough to say aloud: its first real sentence (not a label like "Our house special."), cut
     * at a comma if it runs long.
     */
    static String brief(String description) {
        String chosen = "";
        for (String sentence : description.split("(?<=[.!?])\\s+")) {
            String t = sentence.replaceAll("[.!?]+$", "").trim();
            if (t.split("\\s+").length >= 4) {
                chosen = t;
                break;
            }
        }
        String[] words = chosen.split("\\s+");
        if (words.length > 14) {
            String[] parts = chosen.split(",");
            StringBuilder b = new StringBuilder(parts[0]);
            for (int i = 1; i < parts.length && b.toString().split("\\s+").length < 8; i++) {
                b.append(",").append(parts[i]);
            }
            chosen = b.toString().trim();
        }
        if (chosen.isEmpty()) {
            return "";
        }
        String first = chosen.split(" ")[0];
        return PROPER.contains(first.toLowerCase(java.util.Locale.ROOT)) ? chosen : lowerFirstWord(chosen);
    }

    private static String lowerFirstWord(String s) {
        return s.isEmpty() ? s : Character.toLowerCase(s.charAt(0)) + s.substring(1);
    }

    private String handoff(Conversation c, String reason, Effect[] effect) {
        return handoff(c, reason, effect, say.handoff());
    }

    private String handoff(Conversation c, String reason, Effect[] effect, String words) {
        path.get()[0] = "rules";
        c.stage = Conversation.Stage.HANDOFF;
        c.handoffReason = reason;
        effect[0] = Effect.HANDOFF;
        trace("handoff: " + reason);
        return words.equals(say.handoff()) ? words : words + " " + say.handoff();
    }

    private String miss(Conversation c, Effect[] effect, List<String> unknown) {
        c.misses++;
        trace("not understood (" + c.misses + " in a row)");
        if (c.misses >= 2) {
            return handoff(c, "Didn't understand the caller twice in a row.", effect);
        }
        String first = unknown.isEmpty() ? say.notCaught() : say.notOnMenu(unknown);
        return first + " " + ask(c).replace(say.anythingElse(), c.cart.isEmpty() ? say.whatToOrder() : say.anythingElse());
    }

    // ---- Helpers ----

    private OrderParser.Context context(Conversation c) {
        return new OrderParser.Context(c.cart, c.lastLine, c.askedLine, c.askedGroup, c.mentioned);
    }

    String describe(Cart.Line l) {
        Menu.Item item = shop.lexicon().item(l.itemId());
        return say.line(l.qty(), item == null ? "item" : lower(item.name()), l.modifierIds().stream()
                .map(m -> shop.lexicon().modifier(m)).filter(java.util.Objects::nonNull).map(m -> lower(m.name())).toList(), l.note());
    }

    private String choices(Cart.Line l) {
        return String.join(", ", l.modifierIds().stream().map(m -> lower(shop.lexicon().modifier(m).name())).toList());
    }

    private String said(Conversation c, String text) {
        String t = text.replaceAll("\\s+", " ").trim();
        if (!t.isEmpty()) {
            c.lastSaid = t;
        }
        return t;
    }

    /** Cart changes with menu names instead of ids, for the call record. */
    private String names(List<Act> acts) {
        String s = acts.toString();
        Lexicon lex = shop.lexicon();
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("[A-Za-z]{3}[-_][A-Za-z0-9-]+").matcher(s);
        StringBuilder b = new StringBuilder();
        while (m.find()) {
            String id = m.group();
            String name = lex.item(id) != null ? lex.item(id).name() : lex.modifier(id) != null ? lex.modifier(id).name() : id;
            m.appendReplacement(b, java.util.regex.Matcher.quoteReplacement(name));
        }
        m.appendTail(b);
        return b.toString();
    }

    private void trace(String s) {
        trace.get().add(s);
    }

    /** Regional and proper names that keep their capital mid-sentence. */
    private static final java.util.Set<String> PROPER = java.util.Set.of("hyderabadi", "lucknowi", "kashmiri", "peshwari", "peshawari",
            "punjabi", "goan", "chettinad", "malabar", "awadhi", "bombay", "madras", "mughlai", "kerala", "amritsari", "delhi",
            "bengali", "gujarati", "rajasthani", "mangalorean", "andhra", "chennai", "mysore", "kolkata", "lahori", "afghani",
            "nepali", "indian", "hakka", "kolhapuri", "kashmir", "hyderabad", "lucknow", "coorg", "udupi");

    /** Menu names read naturally mid-sentence: "2 garlic naan", but "Hyderabadi dum biryani" keeps its capital. */
    private static String lower(String s) {
        if (s.isEmpty()) {
            return s;
        }
        String first = s.split(" ")[0];
        if (PROPER.contains(first.toLowerCase(java.util.Locale.ROOT)) || first.length() > 1 && Character.isUpperCase(first.charAt(1))) {
            return s;
        }
        return Character.toLowerCase(s.charAt(0)) + s.substring(1);
    }
}
