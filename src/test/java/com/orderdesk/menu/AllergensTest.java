package com.orderdesk.menu;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class AllergensTest {
    @Test
    void findsAllergensInEverydayWords() {
        assertThat(Allergens.mentionedIn("PEANUT allergy, and no dairy please")).containsExactly("milk", "peanuts");
        assertThat(Allergens.mentionedIn("allergic to nuts")).containsExactly("peanuts", "tree_nuts");
        assertThat(Allergens.mentionedIn("coeliac")).containsExactly("gluten");
        assertThat(Allergens.mentionedIn("no prawns")).containsExactly("shellfish");
        assertThat(Allergens.mentionedIn("")).isEmpty();
        // Whole words only: "eggplant" isn't eggs.
        assertThat(Allergens.mentionedIn("extra eggplant")).isEmpty();
    }
}
