package com.orderdesk.order;

import java.util.List;

/** A cart as a person or the phone assistant builds it: menu ids and quantities, never names or prices. */
public final class Cart {
    private Cart() {}

    public record Line(String itemId, int qty, List<String> modifierIds, String note) {}

    /** A modifier as copied onto an order line. */
    public record LineModifier(String id, String group, String name, long priceDeltaCents) {}

    /** A line after validation, with names and prices taken from the menu. */
    public record PricedLine(String itemId, String name, int qty, long unitPriceCents, List<LineModifier> modifiers,
                             long lineTotalCents, String note, String stationId, String stationName,
                             List<String> allergens, int prepMinutes) {}

    /**
     * Something that stops the cart being placed. The phone assistant turns these into questions ("Which spice
     * level would you like?"), so each says which line and which choice it's about.
     */
    public record Problem(int line, String code, String message, String groupId, String groupName) {}

    /** A line containing an allergen the customer mentioned. Shown; doesn't block the order. */
    public record AllergyWarning(int line, String allergen, String message) {}

    public record Priced(List<PricedLine> lines, List<Problem> problems, List<AllergyWarning> warnings,
                         long subtotalCents, long taxCents, long totalCents) {
        public boolean ok() {
            return problems.isEmpty() && !lines.isEmpty();
        }
    }
}
