package com.orderdesk.order;

import com.orderdesk.menu.Menu;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class CartValidatorTest {
    static final Menu.Modifier MILD = new Menu.Modifier("m-mild", "g-spice", "Mild", 0, List.of(), List.of(), true, 0);
    static final Menu.Modifier HOT = new Menu.Modifier("m-hot", "g-spice", "Hot", 0, List.of(), List.of(), true, 1);
    static final Menu.Modifier PILAU = new Menu.Modifier("m-pilau", "g-rice", "Pilau rice", 350, List.of(), List.of(), true, 0);
    static final Menu.Modifier PRAWN = new Menu.Modifier("m-prawn", "g-protein", "Prawn", 300, List.of("shellfish"), List.of(), false, 0);
    static final Menu MENU = new Menu(
            List.of(new Menu.Station("s-tandoor", "Tandoor", 0)),
            List.of(new Menu.Category("c", "Mains", 0)),
            List.of(
                    new Menu.Item("i-tikka", "c", "Chicken tikka", "", 1399, 15, "s-tandoor", List.of("milk"), List.of(), List.of(),
                            true, null, null, 0, List.of("g-spice", "g-rice")),
                    new Menu.Item("i-naan", "c", "Garlic naan", "", 449, 4, "s-tandoor", List.of("gluten"), List.of(), List.of(),
                            true, null, null, 1, List.of()),
                    new Menu.Item("i-gone", "c", "Lamb chops", "", 1899, 20, null, List.of(), List.of(), List.of(),
                            false, null, null, 2, List.of()),
                    new Menu.Item("i-lunch", "c", "Thali", "", 1299, 10, null, List.of(), List.of(), List.of(),
                            true, 11 * 60, 15 * 60, 3, List.of()),
                    new Menu.Item("i-curry", "c", "Curry", "", 1400, 15, null, List.of(), List.of(), List.of(),
                            true, null, null, 4, List.of("g-protein"))),
            List.of(
                    new Menu.ModifierGroup("g-spice", "Spice level", 1, 1, 0, List.of(MILD, HOT)),
                    new Menu.ModifierGroup("g-rice", "Add rice", 0, 1, 1, List.of(PILAU)),
                    new Menu.ModifierGroup("g-protein", "Protein", 1, 1, 2, List.of(PRAWN))));

    static Cart.Priced price(List<Cart.Line> lines, String allergyNote) {
        return CartValidator.price(MENU, lines, 18 * 60, 8.25, allergyNote);
    }

    @Test
    void pricesComeFromTheMenuIncludingModifiersAndTax() {
        Cart.Priced p = price(List.of(
                new Cart.Line("i-tikka", 2, List.of("m-hot", "m-pilau"), " extra lemon "),
                new Cart.Line("i-naan", 1, List.of(), null)), "");
        assertThat(p.problems()).isEmpty();
        assertThat(p.lines().get(0).lineTotalCents()).isEqualTo(2 * (1399 + 350));
        assertThat(p.lines().get(0).note()).isEqualTo("extra lemon");
        assertThat(p.lines().get(0).stationName()).isEqualTo("Tandoor");
        assertThat(p.subtotalCents()).isEqualTo(2 * 1749 + 449);
        // 3947 × 8.25% = 325.63, rounded half up.
        assertThat(p.taxCents()).isEqualTo(326);
        assertThat(p.totalCents()).isEqualTo(3947 + 326);
        assertThat(p.ok()).isTrue();
    }

    @Test
    void aMissingRequiredChoiceNamesTheGroup() {
        Cart.Priced p = price(List.of(new Cart.Line("i-tikka", 1, List.of(), null)), "");
        assertThat(p.problems()).singleElement().satisfies(pr -> {
            assertThat(pr.code()).isEqualTo("MISSING_CHOICE");
            assertThat(pr.groupId()).isEqualTo("g-spice");
            assertThat(pr.message()).isEqualTo("Choose a spice level for Chicken tikka.");
        });
        assertThat(p.ok()).isFalse();
    }

    @Test
    void tooManyChoicesInAGroupIsAProblem() {
        Cart.Priced p = price(List.of(new Cart.Line("i-tikka", 1, List.of("m-mild", "m-hot"), null)), "");
        assertThat(p.problems()).extracting(Cart.Problem::code).containsExactly("TOO_MANY_CHOICES");
    }

    @Test
    void choicesFromAnotherItemAreRefused() {
        Cart.Priced p = price(List.of(new Cart.Line("i-naan", 1, List.of("m-hot"), null)), "");
        assertThat(p.problems()).extracting(Cart.Problem::code).containsExactly("UNKNOWN_MODIFIER");
    }

    @Test
    void unknownSoldOutAndOffHoursItemsAreRefused() {
        Cart.Priced p = price(List.of(
                new Cart.Line("i-nope", 1, List.of(), null),
                new Cart.Line("i-gone", 1, List.of(), null),
                new Cart.Line("i-lunch", 1, List.of(), null),
                new Cart.Line("i-curry", 1, List.of("m-prawn"), null)), "");
        assertThat(p.problems()).extracting(Cart.Problem::code)
                .containsExactly("UNKNOWN_ITEM", "ITEM_UNAVAILABLE", "NOT_SERVED_NOW", "MODIFIER_UNAVAILABLE");
        assertThat(p.problems().get(0).line()).isZero();
        assertThat(p.problems().get(3).line()).isEqualTo(3);
    }

    @Test
    void lunchItemsAreServedAtLunch() {
        Cart.Priced p = CartValidator.price(MENU, List.of(new Cart.Line("i-lunch", 1, List.of(), null)), 12 * 60, 0, "");
        assertThat(p.problems()).isEmpty();
    }

    @Test
    void quantitiesAreBounded() {
        assertThat(price(List.of(new Cart.Line("i-naan", 0, List.of(), null)), "").problems())
                .extracting(Cart.Problem::code).containsExactly("BAD_QTY");
        assertThat(price(List.of(new Cart.Line("i-naan", 100, List.of(), null)), "").problems())
                .extracting(Cart.Problem::code).containsExactly("BAD_QTY");
    }

    @Test
    void anEmptyCartCantBePlaced() {
        assertThat(price(List.of(), "").ok()).isFalse();
    }

    @Test
    void allergiesTheCustomerMentionsAreFlaggedOnTheLinesThatContainThem() {
        Cart.Priced p = price(List.of(
                new Cart.Line("i-tikka", 1, List.of("m-mild"), null),
                new Cart.Line("i-naan", 1, List.of(), null)), "Severe dairy allergy");
        assertThat(p.warnings()).singleElement().satisfies(w -> {
            assertThat(w.line()).isZero();
            assertThat(w.allergen()).isEqualTo("milk");
            assertThat(w.message()).isEqualTo("Chicken tikka contains milk / dairy.");
        });
        // A warning informs; it doesn't block.
        assertThat(p.ok()).isTrue();
    }
}
