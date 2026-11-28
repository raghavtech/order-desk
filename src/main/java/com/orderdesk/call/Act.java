package com.orderdesk.call;

import java.util.ArrayList;
import java.util.List;

/**
 * One change to the cart, from the parser or the language model. A line is named either by its position or by the
 * item on it ("no lassi"); a null line with no item means the line the caller was last talking about.
 */
public final class Act {
    public enum Op { ADD, EDIT, REMOVE }

    public Op op;
    public String itemId;
    /** A cart line, 0-based. */
    public Integer line;
    public Integer qty;
    /** For an ADD, its choices; for an EDIT, choices to add (replacing others in a pick-one group). */
    public List<String> mods = new ArrayList<>();
    public List<String> removeMods = new ArrayList<>();
    /** For an EDIT from the language model: the line's whole set of choices. */
    public List<String> setMods;
    public String note;
    /** The line's choices before a language-model edit, which it may list again without the caller saying them. */
    List<String> kept;
    /**
     * For an ADD where the caller's words fit several dishes ("a biryani" with two biryanis on the menu): the
     * dishes to choose between. {@code itemId} is null until the caller says which.
     */
    public List<String> options = List.of();
    /** For an ADD by the parser: the words that named the item, so the language model's reading can be merged. */
    List<String> said = List.of();
    /** "one hot and one mild": quantities that split this ADD into lines, each with one more choice. */
    final List<Object[]> splits = new ArrayList<>();

    static Act add(String itemId, int qty) {
        Act a = new Act();
        a.op = Op.ADD;
        a.itemId = itemId;
        a.qty = qty;
        return a;
    }

    static Act edit(String itemId, Integer line) {
        Act a = new Act();
        a.op = Op.EDIT;
        a.itemId = itemId;
        a.line = line;
        return a;
    }

    static Act remove(String itemId, Integer line) {
        Act a = new Act();
        a.op = Op.REMOVE;
        a.itemId = itemId;
        a.line = line;
        return a;
    }

    @Override
    public String toString() {
        return op + (itemId != null ? " " + itemId : "") + (line != null ? " line " + line : "") + (qty != null ? " ×" + qty : "")
                + (mods.isEmpty() ? "" : " +" + mods) + (removeMods.isEmpty() ? "" : " -" + removeMods)
                + (setMods != null ? " =" + setMods : "") + (note != null ? " \"" + note + "\"" : "");
    }
}
