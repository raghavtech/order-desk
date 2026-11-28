package com.orderdesk.call;

import com.orderdesk.order.Cart;
import com.orderdesk.order.Order;
import com.orderdesk.order.Quote;

import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

/**
 * What a conversation needs from the shop. The live line uses the real menu, orders and kitchen; the evaluation uses
 * the sample menu and places nothing.
 */
public interface Shop {
    Lexicon lexicon();

    String name();

    String address();

    boolean recording();

    ZoneId zone();

    long now();

    Cart.Priced price(List<Cart.Line> lines, String allergyNote, Long requestedAt);

    Quote quote(List<Cart.PricedLine> lines, Long requestedAt);

    Order place(Conversation c);

    /**
     * Replaces the order placed earlier on this call with the conversation's cart. If the kitchen has already started
     * it, the cart's new lines go in a separate order instead. Returns the order now holding the additions.
     */
    Order amend(Conversation c, List<com.orderdesk.order.Cart.Line> added);

    /** Today's orders for this phone number, newest first. */
    List<Order> ordersFor(String phone);

    Optional<Order> orderNumber(int number);

    Optional<String> customerName(String phone);

    /** The language model's reading of an utterance, or empty when the model is off or fails. */
    Optional<OrderAgent.Understood> askModel(Conversation c, String said);

    String money(long cents);

    /** The owner's persona choices and texts. */
    default com.orderdesk.config.AppSettings.Assistant assistant() {
        return new com.orderdesk.config.AppSettings.Assistant();
    }

    /** Opening hours; off means always open. */
    default com.orderdesk.config.OpeningHours hours() {
        return new com.orderdesk.config.OpeningHours(new com.orderdesk.config.AppSettings.Hours(), zone());
    }

    /** Today's announcement and specials, with expired parts left out. */
    default Today today() {
        return Today.NONE;
    }
}
