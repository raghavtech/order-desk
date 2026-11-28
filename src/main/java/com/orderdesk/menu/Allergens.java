package com.orderdesk.menu;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * The allergens a menu can declare: the US major nine plus mustard and celery, which matter for UK-style menus.
 * Each has the words a customer might use for it, so an allergy note like "nut allergy, no dairy" can be checked
 * against what's in the cart.
 */
public final class Allergens {
    public static final Map<String, String> NAMES;
    private static final Map<String, List<String>> WORDS;

    static {
        Map<String, String> n = new LinkedHashMap<>();
        Map<String, List<String>> w = new LinkedHashMap<>();
        add(n, w, "milk", "Milk / dairy", "milk", "dairy", "lactose", "cream", "butter", "ghee", "paneer", "yogurt", "yoghurt", "cheese");
        add(n, w, "eggs", "Eggs", "egg", "eggs");
        add(n, w, "fish", "Fish", "fish");
        add(n, w, "shellfish", "Shellfish", "shellfish", "prawn", "prawns", "shrimp", "crab", "lobster");
        add(n, w, "tree_nuts", "Tree nuts", "nut", "nuts", "tree nut", "tree nuts", "almond", "almonds", "cashew", "cashews", "pistachio");
        add(n, w, "peanuts", "Peanuts", "peanut", "peanuts", "groundnut", "nut", "nuts");
        add(n, w, "gluten", "Wheat / gluten", "gluten", "wheat", "coeliac", "celiac");
        add(n, w, "soy", "Soy", "soy", "soya");
        add(n, w, "sesame", "Sesame", "sesame");
        add(n, w, "mustard", "Mustard", "mustard");
        add(n, w, "celery", "Celery", "celery");
        NAMES = java.util.Collections.unmodifiableMap(n);
        WORDS = java.util.Collections.unmodifiableMap(w);
    }

    private static void add(Map<String, String> n, Map<String, List<String>> w, String key, String name, String... words) {
        n.put(key, name);
        w.put(key, List.of(words));
    }

    private Allergens() {}

    public static void check(List<String> keys) {
        for (String k : keys) {
            if (!NAMES.containsKey(k)) {
                throw new IllegalArgumentException("\"" + k + "\" isn't a known allergen. Known: " + String.join(", ", NAMES.keySet()) + ".");
            }
        }
    }

    /** The allergens a free-text note mentions, such as "peanut allergy" → peanuts. */
    public static Set<String> mentionedIn(String note) {
        Set<String> out = new TreeSet<>();
        if (note == null || note.isBlank()) {
            return out;
        }
        String text = " " + note.toLowerCase(Locale.ROOT).replaceAll("[^a-z]+", " ") + " ";
        WORDS.forEach((key, words) -> {
            for (String word : words) {
                if (text.contains(" " + word + " ")) {
                    out.add(key);
                    break;
                }
            }
        });
        return out;
    }
}
