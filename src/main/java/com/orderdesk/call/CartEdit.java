package com.orderdesk.call;

import com.orderdesk.menu.Menu;
import com.orderdesk.order.Cart;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Applies {@link Act}s to a cart. Menu ids that don't exist are dropped here, so neither the parser nor the language
 * model can put something on an order that isn't on the menu; the cart validator then checks what's left.
 */
public final class CartEdit {
    /** What happened, for the reply: the lines added or changed, and those removed. */
    public record Result(List<Integer> touched, List<String> removedNames, int lastLine) {}

    private CartEdit() {}

    public static Result apply(Lexicon lex, List<Cart.Line> cart, List<Act> acts, Integer lastLine) {
        List<Integer> touched = new ArrayList<>();
        List<String> removed = new ArrayList<>();
        int last = lastLine == null ? -1 : lastLine;
        for (Act a : acts) {
            switch (a.op) {
                case ADD -> {
                    if (lex.item(a.itemId) == null) {
                        continue;
                    }
                    List<String> mods = valid(lex, a.itemId, a.mods);
                    int qty = Math.max(1, Math.min(99, a.qty == null ? 1 : a.qty));
                    String note = a.note == null ? "" : a.note.trim();
                    int same = -1;
                    for (int i = 0; i < cart.size(); i++) {
                        Cart.Line l = cart.get(i);
                        if (l.itemId().equals(a.itemId) && new LinkedHashSet<>(l.modifierIds()).equals(new LinkedHashSet<>(mods))
                                && Objects.equals(l.note(), note)) {
                            same = i;
                        }
                    }
                    if (same >= 0) {
                        Cart.Line l = cart.get(same);
                        cart.set(same, new Cart.Line(l.itemId(), Math.min(99, l.qty() + qty), l.modifierIds(), l.note()));
                        last = same;
                    } else {
                        cart.add(new Cart.Line(a.itemId, qty, mods, note));
                        last = cart.size() - 1;
                    }
                    touched.add(last);
                }
                case EDIT -> {
                    int i = resolve(cart, a, last);
                    if (i < 0) {
                        continue;
                    }
                    Cart.Line l = cart.get(i);
                    List<String> mods = new ArrayList<>(a.setMods != null ? valid(lex, l.itemId(), a.setMods) : l.modifierIds());
                    for (String m : valid(lex, l.itemId(), a.mods)) {
                        Menu.Modifier mod = lex.modifier(m);
                        if (lex.group(mod.groupId()).maxChoices() == 1) {
                            mods.removeIf(x -> lex.modifier(x) != null && lex.modifier(x).groupId().equals(mod.groupId()));
                        }
                        if (!mods.contains(m)) {
                            mods.add(m);
                        }
                    }
                    mods.removeAll(a.removeMods);
                    int qty = a.qty == null ? l.qty() : a.qty;
                    if (qty <= 0) {
                        removed.add(lex.item(l.itemId()).name());
                        cart.remove(i);
                        last = cart.isEmpty() ? -1 : Math.min(i, cart.size() - 1);
                        continue;
                    }
                    String note = a.note == null ? l.note() : l.note() == null || l.note().isBlank() ? a.note : l.note() + ", " + a.note;
                    cart.set(i, new Cart.Line(l.itemId(), Math.min(99, qty), mods, note));
                    touched.add(i);
                    last = i;
                }
                case REMOVE -> {
                    if (a.line != null) {
                        if (a.line >= 0 && a.line < cart.size()) {
                            removed.add(lex.item(cart.get(a.line).itemId()).name());
                            cart.remove((int) a.line);
                        }
                    } else if (a.itemId != null) {
                        boolean any = cart.removeIf(l -> l.itemId().equals(a.itemId));
                        if (any) {
                            removed.add(lex.item(a.itemId).name());
                        }
                    }
                    last = cart.isEmpty() ? -1 : Math.min(last, cart.size() - 1);
                    touched.clear();
                }
            }
        }
        Set<Integer> distinct = new LinkedHashSet<>(touched);
        distinct.removeIf(i -> i >= cart.size());
        return new Result(List.copyOf(distinct), removed, last);
    }

    private static int resolve(List<Cart.Line> cart, Act a, int last) {
        if (a.line != null) {
            return a.line >= 0 && a.line < cart.size() ? a.line : -1;
        }
        if (a.itemId != null) {
            for (int i = cart.size() - 1; i >= 0; i--) {
                if (cart.get(i).itemId().equals(a.itemId)) {
                    return i;
                }
            }
            return -1;
        }
        return last >= 0 && last < cart.size() ? last : -1;
    }

    /** Only choices this item really offers. */
    private static List<String> valid(Lexicon lex, String itemId, List<String> mods) {
        List<String> out = new ArrayList<>();
        for (String m : mods == null ? List.<String>of() : mods) {
            if (lex.offers(itemId, m) && !out.contains(m)) {
                out.add(m);
            }
        }
        return out;
    }
}
