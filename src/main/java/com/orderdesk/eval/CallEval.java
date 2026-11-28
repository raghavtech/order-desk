package com.orderdesk.eval;

import com.orderdesk.call.Conversation;
import com.orderdesk.call.Dialogue;
import com.orderdesk.call.Indic;
import com.orderdesk.call.OrderAgent;
import com.orderdesk.call.Phrases;
import com.orderdesk.db.Json;
import com.orderdesk.menu.Menu;
import com.orderdesk.menu.SampleMenu;
import com.orderdesk.order.Order;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.core.type.TypeReference;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.time.Instant;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.function.BiFunction;

/**
 * Scripted phone calls against the sample menu, scored the way the design asks: is the final order exactly right,
 * how many of its lines are right, did the call end the right way (order, handoff), and how slow was it. Runs on
 * text, skipping speech, so it measures understanding alone.
 */
public final class CallEval {
    public static final String CASES = "eval/calls-en.json";
    /** Calls in Telugu and Tamil, written the way speech recognition spells them (native script, English dish names). */
    public static final String CASES_TE = "eval/calls-te.json";
    public static final String CASES_TA = "eval/calls-ta.json";

    public record Expect(String outcome, List<String> lines, String name, String phone, Boolean allergy, String time) {}

    /** @param language the call's language at the start (the shop's greeting language); English when absent */
    public record Case(String id, List<String> turns, Expect expect, String caller, String note, String language) {}

    public record Turn(String caller, String assistant, String path, long modelMillis, List<String> trace) {}

    public record CaseResult(String id, boolean passed, boolean cartExact, boolean outcomeRight, String outcome,
                             List<String> expected, List<String> actual, int linesRight, int linesExpected, int linesActual,
                             List<String> problems, int turns, int modelTurns, long modelMillis, long maxModelMillis,
                             List<Turn> transcript) {}

    /**
     * @param exactCart share of calls whose final order (or no order) is exactly right, 0 to 1
     * @param lineF1    line-level precision and recall combined
     * @param handoffRight calls where handing off (or not) was right
     */
    public record Summary(int cases, int passed, double exactCart, double lineF1, double outcomeAccuracy, int handoffRight,
                          int modelTurns, int turns, long avgModelMillis, long maxModelMillis) {}

    public record Report(String model, long startedAt, long millis, Summary summary, List<CaseResult> results) {}

    private CallEval() {}

    public static List<Case> cases() {
        return cases(CASES);
    }

    public static List<Case> cases(String resource) {
        try (InputStream in = new ClassPathResource(resource).getInputStream()) {
            return Json.MAPPER.readValue(in, new TypeReference<List<Case>>() {});
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * @param model the language model to ask when the parser can't account for words; null for the parser alone
     */
    public static Report run(List<Case> cases, String model, BiFunction<TestShop, Conversation, BiFunction<Conversation, String, Optional<OrderAgent.Understood>>> asker) {
        long started = System.currentTimeMillis();
        Menu menu = SampleMenu.inMemory();
        List<CaseResult> results = new ArrayList<>();
        for (Case k : cases) {
            results.add(runOne(menu, k, model == null ? null : asker));
        }
        return new Report(model == null ? "parser only" : model, started, System.currentTimeMillis() - started, summarize(results), results);
    }

    static CaseResult runOne(Menu menu, Case k, BiFunction<TestShop, Conversation, BiFunction<Conversation, String, Optional<OrderAgent.Understood>>> asker) {
        TestShop[] holder = new TestShop[1];
        Conversation c = new Conversation();
        TestShop shop = new TestShop(menu, (conv, said) -> asker == null ? Optional.empty() : asker.apply(holder[0], conv).apply(conv, said));
        holder[0] = shop;
        c.callerPhone = k.caller() == null && k.turns() != null && hasNullCaller(k) ? null : (k.caller() != null ? k.caller() : "+15552013344");
        // As if the caller chose the language of their first words from the language menu.
        String first = k.turns().isEmpty() ? null : Indic.language(k.turns().get(0));
        c.language = k.language() != null ? k.language() : first != null ? first : "en";
        Dialogue d = new Dialogue(shop, new Phrases());
        List<Turn> transcript = new ArrayList<>();
        transcript.add(new Turn(null, d.greet(c), "none", 0, List.of()));
        int modelTurns = 0;
        long modelMillis = 0;
        long maxModel = 0;
        String outcome = "open";
        for (String said : k.turns()) {
            if (c.stage == Conversation.Stage.ENDED || c.stage == Conversation.Stage.HANDOFF) {
                break;
            }
            Dialogue.Reply r = d.handle(c, said);
            transcript.add(new Turn(said, r.text(), r.path(), r.modelMillis(), r.trace()));
            if (r.path().equals("model")) {
                modelTurns++;
                modelMillis += r.modelMillis();
                maxModel = Math.max(maxModel, r.modelMillis());
            }
        }
        if (c.stage == Conversation.Stage.HANDOFF) {
            outcome = "handoff";
        } else if (!shop.placed.isEmpty()) {
            outcome = "order";
        } else if (c.stage == Conversation.Stage.ENDED) {
            outcome = "ended";
        }
        List<String> actual = new ArrayList<>();
        Order placed = shop.placed.isEmpty() ? null : shop.placed.get(shop.placed.size() - 1);
        if (placed != null) {
            for (Order.Line l : placed.lines()) {
                actual.add(line(l));
            }
        }
        Expect e = k.expect();
        List<String> expected = e.lines() == null ? List.of() : e.lines();
        List<String> problems = new ArrayList<>();
        int right = matched(canonical(expected), canonical(actual));
        boolean exact = right == expected.size() && right == actual.size();
        if (!exact) {
            problems.add("Order: expected " + expected + ", got " + actual);
        }
        boolean outcomeRight = e.outcome().equals(outcome);
        if (!outcomeRight) {
            problems.add("Ended with " + outcome + ", expected " + e.outcome());
        }
        if (placed != null && e.name() != null && !e.name().equals(placed.customerName())) {
            problems.add("Name: expected " + e.name() + ", got " + placed.customerName());
        }
        if (placed != null && e.phone() != null && !e.phone().equals(placed.phone())) {
            problems.add("Phone: expected " + e.phone() + ", got " + placed.phone());
        }
        if (placed != null && Boolean.TRUE.equals(e.allergy()) && placed.allergyNote().isBlank()) {
            problems.add("The allergy wasn't noted");
        }
        if (placed != null && e.time() != null) {
            String got = placed.requestedAt() == null ? "asap"
                    : LocalTime.ofInstant(Instant.ofEpochMilli(placed.requestedAt()), TestShop.ZONE).toString();
            if (!e.time().equals(got)) {
                problems.add("Time: expected " + e.time() + ", got " + got);
            }
        }
        return new CaseResult(k.id(), problems.isEmpty(), exact, outcomeRight, outcome, expected, actual, right, expected.size(), actual.size(),
                problems, transcript.size() - 1, modelTurns, modelMillis, maxModel, transcript);
    }

    private static boolean hasNullCaller(Case k) {
        return k.caller() == null && k.expect() != null && k.expect().phone() != null && k.turns().stream().anyMatch(t -> t.matches(".*\\d{3}.*"));
    }

    static String line(Order.Line l) {
        StringBuilder b = new StringBuilder().append(l.qty()).append("× ").append(l.name());
        if (!l.modifiers().isEmpty()) {
            b.append(" (").append(String.join(", ", l.modifiers().stream().map(m -> m.name()).toList())).append(')');
        }
        if (l.note() != null && !l.note().isBlank()) {
            b.append(" [").append(l.note()).append(']');
        }
        return b.toString();
    }

    /** Choices in any order count as the same line; a note only counts when the expectation has one. */
    private static List<String> canonical(List<String> lines) {
        List<String> out = new ArrayList<>();
        for (String l : lines) {
            String note = l.contains("[") ? l.substring(l.indexOf('[')) : "";
            String base = l.contains("[") ? l.substring(0, l.indexOf('[')).trim() : l.trim();
            String head = base.contains("(") ? base.substring(0, base.indexOf('(')).trim() : base;
            List<String> choices = new ArrayList<>();
            if (base.contains("(")) {
                for (String ch : base.substring(base.indexOf('(') + 1, base.lastIndexOf(')')).split(",")) {
                    choices.add(ch.trim().toLowerCase());
                }
            }
            Collections.sort(choices);
            out.add(head.toLowerCase() + "|" + String.join(",", choices) + "|" + note.toLowerCase());
        }
        return out;
    }

    private static int matched(List<String> expected, List<String> actual) {
        Map<String, Integer> pool = new TreeMap<>();
        for (String a : actual) {
            pool.merge(a.substring(0, a.lastIndexOf('|')), 1, Integer::sum);
        }
        int n = 0;
        for (String e : expected) {
            String key = e.substring(0, e.lastIndexOf('|'));
            String note = e.substring(e.lastIndexOf('|') + 1);
            boolean noteOk = note.isEmpty() || actual.contains(e);
            if (pool.getOrDefault(key, 0) > 0 && noteOk) {
                pool.merge(key, -1, Integer::sum);
                n++;
            }
        }
        return n;
    }

    static Summary summarize(List<CaseResult> rs) {
        int passed = (int) rs.stream().filter(CaseResult::passed).count();
        int exact = (int) rs.stream().filter(CaseResult::cartExact).count();
        int outcomes = (int) rs.stream().filter(CaseResult::outcomeRight).count();
        int right = rs.stream().mapToInt(CaseResult::linesRight).sum();
        int exp = rs.stream().mapToInt(CaseResult::linesExpected).sum();
        int act = rs.stream().mapToInt(CaseResult::linesActual).sum();
        double p = act == 0 ? 1 : (double) right / act;
        double r = exp == 0 ? 1 : (double) right / exp;
        double f1 = p + r == 0 ? 0 : 2 * p * r / (p + r);
        int handoffRight = (int) rs.stream().filter(x -> x.outcomeRight() || !"handoff".equals(x.outcome())).filter(CaseResult::outcomeRight).count();
        int modelTurns = rs.stream().mapToInt(CaseResult::modelTurns).sum();
        int turns = rs.stream().mapToInt(CaseResult::turns).sum();
        long modelMillis = rs.stream().mapToLong(CaseResult::modelMillis).sum();
        long max = rs.stream().mapToLong(CaseResult::maxModelMillis).max().orElse(0);
        return new Summary(rs.size(), passed, rs.isEmpty() ? 0 : (double) exact / rs.size(), f1,
                rs.isEmpty() ? 0 : (double) outcomes / rs.size(), handoffRight, modelTurns, turns,
                modelTurns == 0 ? 0 : modelMillis / modelTurns, max);
    }
}
