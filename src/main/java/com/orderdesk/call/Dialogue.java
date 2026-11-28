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
        OrderParser.Parse p = parser.parse(text, context(c));
        trace("parsed: " + p.intent() + " " + names(p.acts()) + (p.unknown().isEmpty() ? "" : " unknown " + p.unknown()));
        OrderParser.Intent intent = p.intent();
        List<Act> acts = p.acts();
        List<String> unknown = p.unknown();
        boolean done = p.done() || intent == OrderParser.Intent.DONE;
        path.get()[0] = "rules";
        if (needsModel(p)) {
            Optional<OrderAgent.Understood> m = shop.askModel(c, text);
            if (m.isPresent()) {
                OrderAgent.Understood u = m.get();
                path.get()[0] = "model";
                modelMillis.get()[0] = u.millis();
                trace("model (" + u.millis() + " ms): " + u.intent() + " " + names(u.acts()) + (u.unknown().isEmpty() ? "" : " unknown " + u.unknown()));
                if (u.intent() != OrderParser.Intent.NONE || !u.acts().isEmpty()) {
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
                return status(c, effect);
            }
            case QUESTION -> {
                OrderParser.Question q = p.question() != null ? p.question() : new OrderParser.Question(List.of(), "describe", text);
                return answer(c, q, unknown) + " " + (c.cart.isEmpty() ? say.whatToOrder() : say.anythingElse());
            }
            default -> { }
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
        if (problem != null) {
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
        if (p.intent() == OrderParser.Intent.STATUS) {
            return status(c, effect);
        }
        if (p.intent() == OrderParser.Intent.QUESTION) {
            return answer(c, p.question(), p.unknown()) + " " + say.anythingElse();
        }
        if (p.intent() == OrderParser.Intent.ORDER && !p.acts().isEmpty()) {
            // A second order on the same call.
            c.cart.clear();
            c.lastLine = null;
            c.orderId = null;
            c.allergyAsked = false;
            c.timeAsked = false;
            c.requestedAt = null;
            c.stage = Conversation.Stage.ORDERING;
            return ordering(c, text, effect);
        }
        effect[0] = Effect.END;
        c.stage = Conversation.Stage.ENDED;
        return say.goodbye(shop.name());
    }

    // ---- Status, questions, handoff ----

    private String status(Conversation c, Effect[] effect) {
        path.get()[0] = "rules";
        if (c.orderNumber != null) {
            return describeStatus(shop.orderNumber(c.orderNumber)) + " " + say.anythingElse();
        }
        if (c.callerPhone != null) {
            List<Order> mine = shop.ordersFor(c.callerPhone);
            if (!mine.isEmpty()) {
                return describeStatus(Optional.of(mine.get(0))) + " " + say.anythingElse();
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

    /** Menu names read naturally mid-sentence: "2 garlic naan", but a name like "Hyderabadi biryani" keeps its capital. */
    private static String lower(String s) {
        if (s.isEmpty()) {
            return s;
        }
        String first = s.split(" ")[0];
        return first.length() > 1 && Character.isUpperCase(first.charAt(1)) ? s
                : Character.toLowerCase(s.charAt(0)) + s.substring(1);
    }
}
