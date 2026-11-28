package com.orderdesk.call;

import com.orderdesk.menu.Menu;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Every way a caller can name something on the menu: item and choice names, plus the other names the owner added
 * ("CTM", "dal"). Built once per menu version. Phrases are matched longest first, so "chicken tikka masala" beats
 * "chicken tikka".
 */
public final class Lexicon {
    public enum Kind { ITEM, MODIFIER }

    public record Entry(Kind kind, String id, List<String> words, String groupId) {}

    final Menu menu;
    final List<Entry> entries = new ArrayList<>();
    final Map<String, Menu.Item> items;
    final Map<String, Menu.ModifierGroup> groups;
    final Map<String, Menu.Modifier> modifiers = new HashMap<>();
    final int longest;

    public Lexicon(Menu menu) {
        this.menu = menu;
        this.items = menu.itemsById();
        this.groups = menu.groupsById();
        int max = 1;
        for (Menu.Item i : menu.items()) {
            max = Math.max(max, add(Kind.ITEM, i.id(), i.name(), null));
            for (String a : i.aliases()) {
                max = Math.max(max, add(Kind.ITEM, i.id(), a, null));
            }
        }
        for (Menu.ModifierGroup g : menu.groups()) {
            for (Menu.Modifier m : g.modifiers()) {
                modifiers.put(m.id(), m);
                max = Math.max(max, add(Kind.MODIFIER, m.id(), m.name(), g.id()));
                for (String a : m.aliases()) {
                    max = Math.max(max, add(Kind.MODIFIER, m.id(), a, g.id()));
                }
            }
        }
        this.longest = max;
    }

    private int add(Kind kind, String id, String phrase, String groupId) {
        List<String> words = Words.tokens(phrase);
        if (!words.isEmpty()) {
            entries.add(new Entry(kind, id, words, groupId));
        }
        return words.size();
    }

    /** The entries that match the tokens starting at {@code at}, all of the same (longest) length; empty if none. */
    List<Entry> match(List<String> tokens, int at) {
        for (int len = Math.min(longest, tokens.size() - at); len >= 1; len--) {
            List<Entry> found = new ArrayList<>();
            for (Entry e : entries) {
                if (e.words().size() == len && same(tokens, at, e.words())) {
                    if (found.stream().noneMatch(f -> f.kind() == e.kind() && f.id().equals(e.id()))) {
                        found.add(e);
                    }
                }
            }
            if (!found.isEmpty()) {
                // An exact spelling beats a near miss: "naan" is the plain naan, not a slip for "nan".
                List<Entry> exact = found.stream().filter(e -> exact(tokens, at, e.words())).toList();
                return exact.isEmpty() ? found : exact;
            }
        }
        return List.of();
    }

    private static boolean same(List<String> tokens, int at, List<String> words) {
        for (int k = 0; k < words.size(); k++) {
            String heard = tokens.get(at + k);
            // A one-word match on a filler word would turn "with" or "and" into an item.
            if (words.size() == 1 && Words.FILLER.contains(heard) && !heard.equals(words.get(0))) {
                return false;
            }
            if (!Words.same(heard, words.get(k))) {
                return false;
            }
        }
        return true;
    }

    private static boolean exact(List<String> tokens, int at, List<String> words) {
        for (int k = 0; k < words.size(); k++) {
            if (!Words.stem(tokens.get(at + k)).equals(Words.stem(words.get(k)))) {
                return false;
            }
        }
        return true;
    }

    /** Whether the item offers this choice. */
    boolean offers(String itemId, String modifierId) {
        Menu.Item item = items.get(itemId);
        Menu.Modifier m = modifiers.get(modifierId);
        return item != null && m != null && item.groupIds().contains(m.groupId());
    }

    Menu.Modifier modifier(String id) {
        return modifiers.get(id);
    }

    Menu.Item item(String id) {
        return items.get(id);
    }

    Menu.ModifierGroup group(String id) {
        return groups.get(id);
    }
}
