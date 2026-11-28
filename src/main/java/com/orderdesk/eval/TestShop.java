package com.orderdesk.eval;

import com.orderdesk.call.Conversation;
import com.orderdesk.call.Lexicon;
import com.orderdesk.call.OrderAgent;
import com.orderdesk.call.Shop;
import com.orderdesk.menu.Menu;
import com.orderdesk.order.Cart;
import com.orderdesk.order.CartValidator;
import com.orderdesk.order.Order;
import com.orderdesk.order.Quote;
import com.orderdesk.order.QuoteService;

import java.text.NumberFormat;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiFunction;

/**
 * A shop for testing the phone assistant: a given menu, a fixed clock (6 pm), an empty kitchen and no database.
 * Placing an order records it here instead of sending it to the kitchen.
 */
public class TestShop implements Shop {
    public static final ZoneId ZONE = ZoneId.of("America/Chicago");

    private final Menu menu;
    private final Lexicon lexicon;
    private final long now;
    private final BiFunction<Conversation, String, Optional<OrderAgent.Understood>> model;
    public final List<Order> placed = new ArrayList<>();
    /** The owner's persona choices, opening hours and today's announcement and specials; change them in tests. */
    public com.orderdesk.config.AppSettings.Assistant assistant = new com.orderdesk.config.AppSettings.Assistant();
    public com.orderdesk.config.AppSettings.Hours hours = new com.orderdesk.config.AppSettings.Hours();
    public com.orderdesk.call.Today today = com.orderdesk.call.Today.NONE;
    private int nextNumber = 101;

    public TestShop(Menu menu, BiFunction<Conversation, String, Optional<OrderAgent.Understood>> model) {
        this.menu = menu;
        this.lexicon = new Lexicon(menu);
        this.now = ZonedDateTime.of(2026, 11, 27, 18, 0, 0, 0, ZONE).toInstant().toEpochMilli();
        this.model = model;
    }

    @Override public Lexicon lexicon() { return lexicon; }
    @Override public String name() { return "Spice Route"; }
    @Override public String address() { return "12 Main Street"; }
    @Override public boolean recording() { return true; }
    @Override public ZoneId zone() { return ZONE; }
    @Override public long now() { return now; }
    @Override public com.orderdesk.config.AppSettings.Assistant assistant() { return assistant; }
    @Override public com.orderdesk.config.OpeningHours hours() { return new com.orderdesk.config.OpeningHours(hours, ZONE); }
    @Override public com.orderdesk.call.Today today() { return today; }

    @Override
    public Cart.Priced price(List<Cart.Line> lines, String allergyNote, Long requestedAt) {
        ZonedDateTime t = Instant.ofEpochMilli(requestedAt == null ? now : requestedAt).atZone(ZONE);
        return CartValidator.price(menu, lines, t.getHour() * 60 + t.getMinute(), 0, allergyNote);
    }

    @Override
    public Quote quote(List<Cart.PricedLine> lines, Long requestedAt) {
        int[] size = QuoteService.size(lines, 3);
        return QuoteService.quote(size[0], size[1], requestedAt, now, Map.of(), 36, ZONE);
    }

    @Override
    public Order place(Conversation c) {
        Cart.Priced p = price(c.cart, c.allergyNote, c.requestedAt);
        if (!p.ok()) {
            throw new IllegalArgumentException(p.problems().get(0).message());
        }
        Quote q = quote(p.lines(), c.requestedAt);
        List<Order.Line> lines = new ArrayList<>();
        for (int i = 0; i < p.lines().size(); i++) {
            Cart.PricedLine l = p.lines().get(i);
            lines.add(new Order.Line("l" + i, i + 1, l.itemId(), l.name(), l.qty(), l.unitPriceCents(), l.modifiers(), l.lineTotalCents(),
                    l.note(), l.stationId(), l.stationName(), l.allergens(), l.prepMinutes()));
        }
        Order o = new Order("ord-" + nextNumber, nextNumber++, "2026-11-27", Order.Channel.AI_PHONE, Order.State.PLACED, null, c.name,
                c.phone, c.allergyNote, "", c.requestedAt, q.promisedAt(), q.fireAt(), q.leadMinutes(), q.workMinutes(), now, null, null,
                null, null, null, null, p.subtotalCents(), p.taxCents(), p.totalCents(), Order.Payment.UNPAID, null, null, now, lines, p.warnings(), null);
        placed.add(o);
        return o;
    }

    /** Replaces the last order placed, as the real shop does while the kitchen hasn't started it. */
    @Override
    public Order amend(Conversation c, List<Cart.Line> added) {
        Order old = placed.remove(placed.size() - 1);
        nextNumber = old.number();
        return place(c);
    }

    @Override
    public List<Order> ordersFor(String phone) {
        List<Order> mine = new ArrayList<>(placed.stream().filter(o -> phone.equals(o.phone())).toList());
        java.util.Collections.reverse(mine);
        return mine;
    }

    @Override
    public Optional<Order> orderNumber(int number) {
        return placed.stream().filter(o -> o.number() == number).findFirst();
    }

    @Override
    public Optional<String> customerName(String phone) {
        return Optional.empty();
    }

    @Override
    public Optional<OrderAgent.Understood> askModel(Conversation c, String said) {
        return model == null ? Optional.empty() : model.apply(c, said);
    }

    @Override
    public String money(long cents) {
        return NumberFormat.getCurrencyInstance(Locale.US).format(cents / 100.0);
    }
}
