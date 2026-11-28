package com.orderdesk.order;

import com.orderdesk.menu.Allergens;
import com.orderdesk.menu.Menu;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Checks a cart against the live menu and prices it. This is the "code decides" half of the phone assistant: the
 * assistant proposes lines by menu id, and only what passes here can be placed. Every price comes from the menu.
 */
public final class CartValidator {
    public static final int MAX_QTY = 99;
    public static final int MAX_LINES = 60;
    public static final int MAX_NOTE = 300;

    private CartValidator() {}

    /**
     * @param minuteOfDay the shop's time of day, for items served only at some hours
     * @param taxRatePercent from settings
     * @param allergyNote what the customer said about allergies, checked against each line
     */
    public static Cart.Priced price(Menu menu, List<Cart.Line> lines, int minuteOfDay, double taxRatePercent, String allergyNote) {
        Map<String, Menu.Item> items = menu.itemsById();
        Map<String, Menu.ModifierGroup> groups = menu.groupsById();
        Map<String, Menu.Station> stations = menu.stationsById();
        List<Cart.PricedLine> priced = new ArrayList<>();
        List<Cart.Problem> problems = new ArrayList<>();
        if (lines == null || lines.isEmpty()) {
            problems.add(new Cart.Problem(-1, "EMPTY", "The order has no items.", null, null));
            return new Cart.Priced(List.of(), problems, List.of(), 0, 0, 0);
        }
        if (lines.size() > MAX_LINES) {
            problems.add(new Cart.Problem(-1, "TOO_MANY_LINES", "An order can have up to " + MAX_LINES + " lines.", null, null));
        }
        for (int i = 0; i < lines.size(); i++) {
            Cart.Line line = lines.get(i);
            Menu.Item item = line.itemId() == null ? null : items.get(line.itemId());
            if (item == null) {
                problems.add(new Cart.Problem(i, "UNKNOWN_ITEM", "That item isn't on the menu.", null, null));
                continue;
            }
            if (!item.available()) {
                problems.add(new Cart.Problem(i, "ITEM_UNAVAILABLE", item.name() + " is sold out today.", null, null));
            } else if (!item.servedAt(minuteOfDay)) {
                problems.add(new Cart.Problem(i, "NOT_SERVED_NOW", item.name() + " isn't served at this time of day.", null, null));
            }
            if (line.qty() < 1 || line.qty() > MAX_QTY) {
                problems.add(new Cart.Problem(i, "BAD_QTY", "Quantity is between 1 and " + MAX_QTY + ".", null, null));
            }
            String note = line.note() == null ? "" : line.note().trim();
            if (note.length() > MAX_NOTE) {
                problems.add(new Cart.Problem(i, "NOTE_TOO_LONG", "Notes are up to " + MAX_NOTE + " characters.", null, null));
            }

            // Which of the item's groups each chosen modifier belongs to.
            Map<String, Menu.Modifier> offered = new HashMap<>();
            for (String gid : item.groupIds()) {
                Menu.ModifierGroup g = groups.get(gid);
                if (g != null) {
                    g.modifiers().forEach(m -> offered.put(m.id(), m));
                }
            }
            Map<String, Integer> chosenPerGroup = new HashMap<>();
            List<Cart.LineModifier> mods = new ArrayList<>();
            Set<String> allergens = new TreeSet<>(item.allergens());
            long modsCents = 0;
            Set<String> chosen = new LinkedHashSet<>(line.modifierIds() == null ? List.of() : line.modifierIds());
            for (String mid : chosen) {
                Menu.Modifier m = offered.get(mid);
                if (m == null) {
                    problems.add(new Cart.Problem(i, "UNKNOWN_MODIFIER", "That choice isn't offered with " + item.name() + ".", null, null));
                    continue;
                }
                Menu.ModifierGroup g = groups.get(m.groupId());
                if (!m.available()) {
                    problems.add(new Cart.Problem(i, "MODIFIER_UNAVAILABLE", m.name() + " is sold out today.", g.id(), g.name()));
                }
                chosenPerGroup.merge(g.id(), 1, Integer::sum);
                mods.add(new Cart.LineModifier(m.id(), g.name(), m.name(), m.priceDeltaCents()));
                allergens.addAll(m.allergens());
                modsCents += m.priceDeltaCents();
            }
            for (String gid : item.groupIds()) {
                Menu.ModifierGroup g = groups.get(gid);
                if (g == null) {
                    continue;
                }
                int n = chosenPerGroup.getOrDefault(gid, 0);
                if (n < g.minChoices()) {
                    problems.add(new Cart.Problem(i, "MISSING_CHOICE", g.minChoices() == 1
                            ? "Choose a " + g.name().toLowerCase() + " for " + item.name() + "."
                            : "Choose " + g.minChoices() + " options of " + g.name().toLowerCase() + " for " + item.name() + ".", g.id(), g.name()));
                }
                if (n > g.maxChoices()) {
                    problems.add(new Cart.Problem(i, "TOO_MANY_CHOICES", "Choose at most " + g.maxChoices() + " of "
                            + g.name().toLowerCase() + " for " + item.name() + ".", g.id(), g.name()));
                }
            }
            long unit = Math.max(0, item.priceCents() + modsCents);
            int qty = Math.max(1, Math.min(MAX_QTY, line.qty()));
            Menu.Station st = item.stationId() == null ? null : stations.get(item.stationId());
            priced.add(new Cart.PricedLine(item.id(), item.name(), qty, item.priceCents(), List.copyOf(mods), unit * qty, note,
                    st == null ? null : st.id(), st == null ? null : st.name(), List.copyOf(allergens), item.prepMinutes()));
        }
        long subtotal = priced.stream().mapToLong(Cart.PricedLine::lineTotalCents).sum();
        long tax = tax(subtotal, taxRatePercent);
        return new Cart.Priced(List.copyOf(priced), List.copyOf(problems), warnings(priced, allergyNote), subtotal, tax, subtotal + tax);
    }

    static long tax(long subtotalCents, double ratePercent) {
        return BigDecimal.valueOf(subtotalCents).multiply(BigDecimal.valueOf(ratePercent))
                .divide(BigDecimal.valueOf(100), 0, RoundingMode.HALF_UP).longValueExact();
    }

    public static List<Cart.AllergyWarning> warnings(List<Cart.PricedLine> lines, String allergyNote) {
        Set<String> mentioned = Allergens.mentionedIn(allergyNote);
        List<Cart.AllergyWarning> out = new ArrayList<>();
        if (mentioned.isEmpty()) {
            return out;
        }
        for (int i = 0; i < lines.size(); i++) {
            Cart.PricedLine l = lines.get(i);
            for (String a : l.allergens()) {
                if (mentioned.contains(a)) {
                    out.add(new Cart.AllergyWarning(i, a, l.name() + " contains " + Allergens.NAMES.get(a).toLowerCase() + "."));
                }
            }
        }
        return out;
    }
}
