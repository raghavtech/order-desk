package com.orderdesk.call;

import com.orderdesk.order.Cart;

import java.util.ArrayList;
import java.util.List;

/** Where one phone conversation is: the stage, the cart so far, and what's known about the caller. */
public class Conversation {
    public enum Stage {
        /** Choosing the call's language from the menu ("press 1 for English, 2 for Telugu"). */
        LANGUAGE,
        /** Taking items. */
        ORDERING,
        NAME,
        /** Asking whether the caller-ID number is the one to use. */
        PHONE,
        /** Waiting for a phone number to be said. */
        PHONE_NUMBER,
        ALLERGY,
        TIME,
        /** The order was read back; waiting for a yes. */
        READBACK,
        /** Placed; asked whether there's anything else. */
        PLACED,
        /** Asked for the order number of an earlier order. */
        STATUS_NUMBER,
        /** Waiting for a person to take the call. */
        HANDOFF,
        ENDED
    }

    public Stage stage = Stage.ORDERING;
    /** The call's language. Chosen at the start from the language menu, and kept for the whole call. */
    public String language = "en";
    /** The languages offered in the menu, in order: option 1 is the first. */
    public java.util.List<String> languages = java.util.List.of();
    /** The language speech recognition heard this turn, while the language is being chosen; null otherwise. */
    public String heardLanguage;
    public int languageMisses;
    /** Caller ID, E.164; null on a line without it. */
    public String callerPhone;
    public final List<Cart.Line> cart = new ArrayList<>();
    public Integer lastLine;
    /** The line and choice group the last question was about ("Which spice level for the chicken tikka?"). */
    public Integer askedLine;
    public String askedGroup;
    public String name;
    /** A returning customer's name, offered for a yes. */
    public String suggestedName;
    public String phone;
    public boolean phoneSettled;
    public String allergyNote = "";
    public boolean allergyAsked;
    public Long requestedAt;
    public boolean timeAsked;
    /** Utterances in a row that weren't understood. Two hand the call to a person. */
    public int misses;
    public String lastSaid;
    /** The last turn was about an order's status, so a bare number next ("I'm asking about 103") is another one. */
    public boolean talkingStatus;
    /** Adding to an order already placed on this call. */
    public boolean amending;
    /** A dish the caller wants, waiting for them to say which one ("Which biryani would you like?"). */
    public Act choosing;
    /** The item the caller just asked about, for "I'll take one". */
    public String mentioned;
    public String orderId;
    public Integer orderNumber;
    public Long promisedAt;
    public String handoffReason;
    /** After a "no" at the read-back, finishing the changes goes straight back to it. */
    public boolean revising;
}
