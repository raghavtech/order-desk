package com.orderdesk.call;

import com.orderdesk.ai.OllamaClient;
import com.orderdesk.config.AppSettings;
import com.orderdesk.config.SettingsService;
import com.orderdesk.order.Cart;
import com.orderdesk.order.CartValidator;
import com.orderdesk.order.Order;
import com.orderdesk.order.OrderService;
import com.orderdesk.order.Quote;
import com.orderdesk.order.QuoteService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.text.NumberFormat;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Currency;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/** The real shop behind a live call: its menu as it is now, its kitchen's load, and its order queue. */
class LiveShop implements Shop {
    private static final Logger log = LoggerFactory.getLogger(LiveShop.class);

    private final String locationId;
    private final String callId;
    private final Lexicon lexicon;
    private final SettingsService settings;
    private final OrderService orders;
    private final QuoteService quotes;
    private final OrderAgent agent;
    private final TodayService today;

    LiveShop(String locationId, String callId, Lexicon lexicon, SettingsService settings, OrderService orders, QuoteService quotes,
             OrderAgent agent, TodayService today) {
        this.today = today;
        this.locationId = locationId;
        this.callId = callId;
        this.lexicon = lexicon;
        this.settings = settings;
        this.orders = orders;
        this.quotes = quotes;
        this.agent = agent;
    }

    private AppSettings cfg() {
        return settings.get(locationId);
    }

    @Override public Lexicon lexicon() { return lexicon; }
    @Override public String name() { return cfg().business.name; }
    @Override public String address() { return cfg().business.address; }
    @Override public boolean recording() { return cfg().recording.enabled; }
    @Override public ZoneId zone() { return settings.zone(locationId); }
    @Override public long now() { return System.currentTimeMillis(); }
    @Override public AppSettings.Assistant assistant() { return cfg().assistant; }
    @Override public com.orderdesk.config.OpeningHours hours() { return new com.orderdesk.config.OpeningHours(cfg().hours, zone()); }
    @Override public Today today() { return today.current(locationId); }

    @Override
    public Cart.Priced price(List<Cart.Line> lines, String allergyNote, Long requestedAt) {
        ZonedDateTime t = Instant.ofEpochMilli(requestedAt == null ? now() : requestedAt).atZone(zone());
        return CartValidator.price(lexicon.menu, lines, t.getHour() * 60 + t.getMinute(), cfg().business.taxRatePercent, allergyNote);
    }

    @Override
    public Quote quote(List<Cart.PricedLine> lines, Long requestedAt) {
        return quotes.quote(locationId, lines, requestedAt, now(), null);
    }

    @Override
    public Order place(Conversation c) {
        String phone = c.phone != null ? c.phone : c.callerPhone;
        return orders.place(locationId, OrderService.Actor.ASSISTANT, new OrderService.Draft(List.copyOf(c.cart), c.name, phone,
                c.allergyNote, "", c.requestedAt, Order.Channel.AI_PHONE), callId);
    }

    @Override
    public Order amend(Conversation c, List<Cart.Line> added) {
        String phone = c.phone != null ? c.phone : c.callerPhone;
        Order current = orders.find(locationId, c.orderId);
        if (current.state() == Order.State.SCHEDULED || current.state() == Order.State.PLACED) {
            return orders.edit(locationId, OrderService.Actor.ASSISTANT, c.orderId, new OrderService.Draft(List.copyOf(c.cart), c.name, phone,
                    c.allergyNote, current.notes(), current.requestedAt(), Order.Channel.AI_PHONE));
        }
        return orders.place(locationId, OrderService.Actor.ASSISTANT, new OrderService.Draft(List.copyOf(added), c.name, phone,
                c.allergyNote, "", c.requestedAt, Order.Channel.AI_PHONE), callId);
    }

    @Override
    public List<Order> ordersFor(String phone) {
        return orders.search(locationId, phone).stream()
                .filter(o -> o.day().equals(orders.today(locationId)) && o.state() != Order.State.CANCELLED).toList();
    }

    @Override
    public Optional<Order> orderNumber(int number) {
        return orders.search(locationId, String.valueOf(number)).stream().findFirst();
    }

    @Override
    public Optional<String> customerName(String phone) {
        return orders.customer(locationId, phone).map(cu -> cu.name());
    }

    @Override
    public Optional<OrderAgent.Understood> askModel(Conversation c, String said) {
        AppSettings s = cfg();
        try {
            return Optional.of(agent.understand(s.ollama, s.ollama.chatModel, lexicon, c.cart, c.lastSaid, said,
                    Duration.ofSeconds(s.ollama.timeoutSeconds), s.assistant.instructions));
        } catch (OllamaClient.Failure e) {
            log.warn("Language model unavailable on call {}: {}", callId, e.getMessage());
            return Optional.empty();
        }
    }

    @Override
    public String money(long cents) {
        NumberFormat f = NumberFormat.getCurrencyInstance(Locale.US);
        f.setCurrency(Currency.getInstance(cfg().business.currency));
        return f.format(cents / 100.0);
    }
}
