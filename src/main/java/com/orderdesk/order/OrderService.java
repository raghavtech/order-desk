package com.orderdesk.order;

import com.orderdesk.config.AppSettings;
import com.orderdesk.config.SettingsService;
import com.orderdesk.db.Ids;
import com.orderdesk.events.EventHub;
import com.orderdesk.menu.MenuService;
import com.orderdesk.staff.Role;
import com.orderdesk.staff.Staff;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Orders from every channel. Placing re-prices the cart from the live menu and re-quotes the pickup time, both under
 * one lock per shop, so two orders placed at the same moment can't both take the last room in a slot. Every change
 * of state is recorded with who made it, and announced to the screens.
 */
@Service
public class OrderService {
    private final OrderRepository repo;
    private final CustomerRepository customers;
    private final MenuService menu;
    private final QuoteService quotes;
    private final SettingsService settings;
    private final EventHub events;
    private final TransactionTemplate tx;
    private final org.springframework.context.ApplicationEventPublisher spring;

    /** An order just made ready, for the "ready" text. */
    public record Ready(String locationId, String orderId) {}
    private final Map<String, Object> locks = new ConcurrentHashMap<>();

    public OrderService(OrderRepository repo, CustomerRepository customers, MenuService menu, QuoteService quotes,
                        SettingsService settings, EventHub events, TransactionTemplate tx,
                        org.springframework.context.ApplicationEventPublisher spring) {
        this.spring = spring;
        this.repo = repo;
        this.customers = customers;
        this.menu = menu;
        this.quotes = quotes;
        this.settings = settings;
        this.events = events;
        this.tx = tx;
    }

    /** Who did something to an order: a person, the phone assistant, or the system itself. */
    public record Actor(String type, String id, String name, Role role) {
        public static Actor of(Staff s) {
            return new Actor("STAFF", s.id(), s.name(), s.role());
        }

        static final Actor SYSTEM = new Actor("SYSTEM", null, "Order Desk", null);
        public static final Actor ASSISTANT = new Actor("AI", null, "Phone assistant", null);
    }

    public record Draft(List<Cart.Line> lines, String customerName, String phone, String allergyNote, String notes,
                        Long requestedAt, Order.Channel channel) {}

    public record Checked(Cart.Priced priced, Quote quote) {}

    /** Prices and quotes a cart without placing it, for order entry to show as the order is built. */
    public Checked check(String locationId, Draft d, String excludeOrderId) {
        long now = System.currentTimeMillis();
        Cart.Priced priced = price(locationId, d, now);
        Quote quote = priced.lines().isEmpty() ? null : quotes.quote(locationId, priced.lines(), d.requestedAt(), now, excludeOrderId);
        return new Checked(priced, quote);
    }

    public static class CartProblems extends RuntimeException {
        public final transient Cart.Priced priced;

        CartProblems(Cart.Priced priced) {
            super(priced.problems().isEmpty() ? "The order has no items." : priced.problems().get(0).message());
            this.priced = priced;
        }
    }

    public Order place(String locationId, Actor actor, Draft d) {
        return place(locationId, actor, d, null);
    }

    /** @param callId the phone call the order came from, so its record links to the order */
    public Order place(String locationId, Actor actor, Draft d, String callId) {
        String name = clean(d.customerName(), 120);
        if (name.isEmpty()) {
            throw new IllegalArgumentException("Add the customer's name, so the order can be called out at pickup.");
        }
        Order.Channel channel = d.channel() == null ? Order.Channel.COUNTER : d.channel();
        AppSettings cfg = settings.get(locationId);
        String phone = Phones.normalize(d.phone(), cfg.business.callingCode);
        if (channel != Order.Channel.COUNTER && phone == null) {
            throw new IllegalArgumentException("Add a phone number for a phone order.");
        }
        Order placed;
        synchronized (lock(locationId)) {
            long now = System.currentTimeMillis();
            Cart.Priced priced = price(locationId, d, now);
            if (!priced.ok()) {
                throw new CartProblems(priced);
            }
            Quote q = quotes.quote(locationId, priced.lines(), d.requestedAt(), now, null);
            ZoneId zone = settings.zone(locationId);
            String day = day(now, zone);
            placed = tx.execute(status -> {
                String customerId = phone == null ? null : customers.recordOrder(locationId, phone, name, now);
                int number = repo.nextNumber(locationId, day);
                Order o = new Order(Ids.next("ord"), number, day, channel, q.scheduled() ? Order.State.SCHEDULED : Order.State.PLACED,
                        customerId, name, phone, clean(d.allergyNote(), 500), clean(d.notes(), 1000), d.requestedAt(),
                        q.promisedAt(), q.fireAt(), q.leadMinutes(), q.workMinutes(), now, null, null, null, null, null, null,
                        priced.subtotalCents(), priced.taxCents(), priced.totalCents(), Order.Payment.UNPAID,
                        actor.id(), callId, now, lines(priced), priced.warnings(), null);
                repo.insert(locationId, o);
                repo.event(o.id(), actor.type(), actor.id(), actor.name(), "placed", null, o.state(),
                        channelLabel(channel) + " · " + q.message());
                return o;
            });
        }
        announce(locationId, placed, "placed");
        return placed;
    }

    /**
     * Changes an order's items, customer details or pickup time. Allowed until it's ready. Once the kitchen has
     * started, the kitchen display flags the ticket as changed. The promised time is kept unless the requested time
     * changed, so an edit doesn't silently move someone's pickup.
     */
    public Order edit(String locationId, Actor actor, String id, Draft d) {
        String name = clean(d.customerName(), 120);
        if (name.isEmpty()) {
            throw new IllegalArgumentException("Add the customer's name.");
        }
        AppSettings cfg = settings.get(locationId);
        String phone = Phones.normalize(d.phone(), cfg.business.callingCode);
        Order updated;
        synchronized (lock(locationId)) {
            Order cur = find(locationId, id);
            if (!cur.state().open()) {
                throw new IllegalArgumentException("Order #" + cur.number() + " is " + label(cur.state()) + " and can't be changed.");
            }
            long now = System.currentTimeMillis();
            Cart.Priced priced = price(locationId, d, now);
            if (!priced.ok()) {
                throw new CartProblems(priced);
            }
            boolean retime = !java.util.Objects.equals(d.requestedAt(), cur.requestedAt());
            int[] size = QuoteService.size(priced.lines(), cfg.kitchen.packingMinutes);
            long promised = cur.promisedAt();
            long fire = cur.fireAt();
            Order.State state = cur.state();
            String timing = "";
            if (retime) {
                Quote q = quotes.quote(locationId, priced.lines(), d.requestedAt(), now, id);
                promised = q.promisedAt();
                fire = q.fireAt();
                if (state != Order.State.IN_PROGRESS) {
                    state = q.scheduled() ? Order.State.SCHEDULED : Order.State.PLACED;
                }
                timing = " · " + q.message();
            }
            Long changedAt = cur.state() == Order.State.IN_PROGRESS ? Long.valueOf(now) : cur.changedAt();
            String customerId = phone == null ? cur.customerId()
                    : phone.equals(cur.phone()) ? cur.customerId() : null;
            Order next = new Order(cur.id(), cur.number(), cur.day(), cur.channel(), state, customerId, name, phone,
                    clean(d.allergyNote(), 500), clean(d.notes(), 1000), d.requestedAt(), promised, fire, size[0], size[1],
                    cur.placedAt(), cur.startedAt(), cur.readyAt(), cur.pickedUpAt(), cur.cancelledAt(), cur.cancelReason(),
                    changedAt, priced.subtotalCents(), priced.taxCents(), priced.totalCents(), cur.paymentState(),
                    cur.createdBy(), cur.callId(), now, lines(priced), priced.warnings(), cur.readySmsAt());
            final Order.State newState = state;
            final String detail = describeChange(cur, next) + timing;
            updated = tx.execute(status -> {
                Order n = next;
                if (n.customerId() == null && phone != null) {
                    String cid = customers.recordOrder(locationId, phone, name, now);
                    n = withCustomer(n, cid);
                }
                repo.replaceContents(n);
                repo.event(id, actor.type(), actor.id(), actor.name(), "edited", cur.state(), newState, detail);
                return n;
            });
        }
        announce(locationId, updated, "edited");
        return updated;
    }

    public enum Action { START, READY, RECALL, PICKED_UP, CANCEL, NO_SHOW, PAID, UNPAID }

    /** Kitchen screens can only move tickets through the kitchen. */
    private static final Set<Action> KITCHEN_ACTIONS = EnumSet.of(Action.START, Action.READY, Action.RECALL);

    public Order act(String locationId, Actor actor, String id, Action action, String reason) {
        if (actor.role() == Role.KITCHEN && !KITCHEN_ACTIONS.contains(action)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Kitchen screens can start, finish and recall orders.");
        }
        long now = System.currentTimeMillis();
        Order cur = find(locationId, id);
        Order after = tx.execute(status -> {
            switch (action) {
                case START -> move(cur, actor, EnumSet.of(Order.State.SCHEDULED, Order.State.PLACED), Order.State.IN_PROGRESS, "started_at", now, null, "started");
                case READY -> move(cur, actor, EnumSet.of(Order.State.SCHEDULED, Order.State.PLACED, Order.State.IN_PROGRESS), Order.State.READY, "ready_at", now, null, "ready");
                case RECALL -> move(cur, actor, EnumSet.of(Order.State.READY), Order.State.IN_PROGRESS, null, now, null, "recalled");
                case PICKED_UP -> move(cur, actor, EnumSet.of(Order.State.READY, Order.State.NO_SHOW), Order.State.PICKED_UP, "picked_up_at", now, null, "picked up");
                case NO_SHOW -> move(cur, actor, EnumSet.of(Order.State.READY), Order.State.NO_SHOW, null, now, null, "no-show");
                case CANCEL -> {
                    String why = clean(reason, 300);
                    if (cur.state() == Order.State.IN_PROGRESS && why.isEmpty()) {
                        throw new IllegalArgumentException("The kitchen has started this order. Give a reason for cancelling it.");
                    }
                    move(cur, actor, EnumSet.of(Order.State.SCHEDULED, Order.State.PLACED, Order.State.IN_PROGRESS), Order.State.CANCELLED,
                            "cancelled_at", now, why.isEmpty() ? null : why, "cancelled");
                }
                case PAID, UNPAID -> {
                    if (cur.state() == Order.State.CANCELLED) {
                        throw new IllegalArgumentException("Order #" + cur.number() + " is cancelled.");
                    }
                    Order.Payment p = action == Action.PAID ? Order.Payment.PAID_AT_COUNTER : Order.Payment.UNPAID;
                    repo.setPayment(id, p, now);
                    repo.event(id, actor.type(), actor.id(), actor.name(), action == Action.PAID ? "paid" : "unpaid", null, null, p.name());
                }
            }
            return find(locationId, id);
        });
        announce(locationId, after, action.name().toLowerCase());
        if (action == Action.READY) {
            spring.publishEvent(new Ready(locationId, after.id()));
        }
        return after;
    }

    private void move(Order cur, Actor actor, Set<Order.State> from, Order.State to, String timeColumn, long now, String reason, String type) {
        if (!from.contains(cur.state()) || !repo.transition(cur.id(), from, to, timeColumn, now, reason)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Order #" + cur.number() + " is " + label(cur.state()) + ", so it can't be marked " + label(to) + ". Someone may have just changed it.");
        }
        repo.event(cur.id(), actor.type(), actor.id(), actor.name(), type, cur.state(), to, reason);
    }

    /** Sends scheduled orders to the kitchen when their time comes. Called by {@link OrderScheduler}. */
    void fireDue(long now) {
        for (OrderRepository.Due d : repo.dueToFire(now)) {
            boolean fired = Boolean.TRUE.equals(tx.execute(status -> {
                if (repo.transition(d.id(), EnumSet.of(Order.State.SCHEDULED), Order.State.PLACED, null, now, null)) {
                    repo.event(d.id(), "SYSTEM", null, Actor.SYSTEM.name(), "fired", Order.State.SCHEDULED, Order.State.PLACED, "Sent to the kitchen");
                    return true;
                }
                return false;
            }));
            if (fired) {
                repo.get(d.locationId(), d.id()).ifPresent(o -> announce(d.locationId(), o, "fired"));
            }
        }
    }

    public Order find(String locationId, String id) {
        return repo.get(locationId, id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No such order."));
    }

    /** Today's date in the shop, as orders record it. */
    public String today(String locationId) {
        return day(System.currentTimeMillis(), settings.zone(locationId));
    }

    public List<Order> board(String locationId) {
        return repo.board(locationId, day(System.currentTimeMillis(), settings.zone(locationId)));
    }

    public List<Order> kitchen(String locationId) {
        return repo.kitchen(locationId, System.currentTimeMillis() - 60 * 60_000L);
    }

    public List<Order.Event> history(String locationId, String id) {
        find(locationId, id);
        return repo.events(id);
    }

    /** Finds orders by today's number ("214") or by phone number. */
    public List<Order> search(String locationId, String q) {
        String s = q == null ? "" : q.trim();
        if (s.matches("#?\\d{1,3}")) {
            return repo.search(locationId, null, Integer.parseInt(s.replace("#", "")), day(System.currentTimeMillis(), settings.zone(locationId)), 1);
        }
        String phone = Phones.normalize(s, settings.get(locationId).business.callingCode);
        return phone == null ? List.of() : repo.search(locationId, phone, null, null, 20);
    }

    /** Records that the ready text went out (or why it didn't), and tells the screens. */
    public void texted(String locationId, String orderId, boolean sent, String detail) {
        if (sent) {
            repo.readyTexted(orderId, System.currentTimeMillis());
        }
        repo.event(orderId, "SYSTEM", null, Actor.SYSTEM.name(), sent ? "texted" : "text failed", null, null, detail);
        repo.get(locationId, orderId).ifPresent(o -> announce(locationId, o, "texted"));
    }

    public java.util.Optional<CustomerRepository.Customer> customer(String locationId, String rawPhone) {
        String phone = Phones.normalize(rawPhone, settings.get(locationId).business.callingCode);
        return phone == null ? java.util.Optional.empty() : customers.byPhone(locationId, phone);
    }

    private Cart.Priced price(String locationId, Draft d, long now) {
        AppSettings cfg = settings.get(locationId);
        ZonedDateTime t = Instant.ofEpochMilli(d.requestedAt() != null ? d.requestedAt() : now).atZone(settings.zone(locationId));
        return CartValidator.price(menu.get(locationId), d.lines(), t.getHour() * 60 + t.getMinute(), cfg.business.taxRatePercent, d.allergyNote());
    }

    private static List<Order.Line> lines(Cart.Priced p) {
        List<Order.Line> out = new ArrayList<>();
        for (int i = 0; i < p.lines().size(); i++) {
            Cart.PricedLine l = p.lines().get(i);
            out.add(new Order.Line(OrderRepository.newLineId(), i + 1, l.itemId(), l.name(), l.qty(), l.unitPriceCents(), l.modifiers(),
                    l.lineTotalCents(), l.note(), l.stationId(), l.stationName(), l.allergens(), l.prepMinutes()));
        }
        return out;
    }

    private static Order withCustomer(Order o, String customerId) {
        return new Order(o.id(), o.number(), o.day(), o.channel(), o.state(), customerId, o.customerName(), o.phone(), o.allergyNote(),
                o.notes(), o.requestedAt(), o.promisedAt(), o.fireAt(), o.leadMinutes(), o.workMinutes(), o.placedAt(), o.startedAt(),
                o.readyAt(), o.pickedUpAt(), o.cancelledAt(), o.cancelReason(), o.changedAt(), o.subtotalCents(), o.taxCents(),
                o.totalCents(), o.paymentState(), o.createdBy(), o.callId(), o.updatedAt(), o.lines(), o.allergyWarnings(), o.readySmsAt());
    }

    /** A short description of what an edit changed, for the order's history. */
    static String describeChange(Order before, Order after) {
        List<String> parts = new ArrayList<>();
        if (!summary(before).equals(summary(after))) {
            parts.add("items: " + summary(after));
        }
        if (!before.allergyNote().equals(after.allergyNote())) {
            parts.add("allergy note: " + (after.allergyNote().isEmpty() ? "removed" : after.allergyNote()));
        }
        if (!before.notes().equals(after.notes())) {
            parts.add("notes changed");
        }
        if (!before.customerName().equals(after.customerName()) || !java.util.Objects.equals(before.phone(), after.phone())) {
            parts.add("customer details changed");
        }
        if (!java.util.Objects.equals(before.requestedAt(), after.requestedAt())) {
            parts.add("pickup time changed");
        }
        return parts.isEmpty() ? "no changes" : String.join("; ", parts);
    }

    private static String summary(Order o) {
        return String.join(", ", o.lines().stream().map(l -> l.qty() + "× " + l.name()
                + (l.modifiers().isEmpty() ? "" : " (" + String.join(", ", l.modifiers().stream().map(Cart.LineModifier::name).toList()) + ")")
                + (l.note().isEmpty() ? "" : " [" + l.note() + "]")).toList());
    }

    private void announce(String locationId, Order o, String action) {
        events.publish(locationId, "order", Map.of("id", o.id(), "number", o.number(), "state", o.state().name(), "action", action));
    }

    private Object lock(String locationId) {
        return locks.computeIfAbsent(locationId, k -> new Object());
    }

    static String day(long ms, ZoneId zone) {
        return Instant.ofEpochMilli(ms).atZone(zone).toLocalDate().toString();
    }

    private static String clean(String s, int max) {
        String t = s == null ? "" : s.trim();
        if (t.length() > max) {
            throw new IllegalArgumentException("That text is too long: up to " + max + " characters.");
        }
        return t;
    }

    static String channelLabel(Order.Channel c) {
        return switch (c) {
            case COUNTER -> "Counter";
            case STAFF_PHONE -> "Phone";
            case AI_PHONE -> "Phone assistant";
            case WEB -> "Web";
        };
    }

    static String label(Order.State s) {
        return switch (s) {
            case SCHEDULED -> "scheduled";
            case PLACED -> "waiting for the kitchen";
            case IN_PROGRESS -> "in progress";
            case READY -> "ready";
            case PICKED_UP -> "picked up";
            case CANCELLED -> "cancelled";
            case NO_SHOW -> "not collected";
        };
    }
}
