package com.orderdesk.phone;

import com.orderdesk.config.AppSettings;
import com.orderdesk.config.SettingsService;
import com.orderdesk.db.Audit;
import com.orderdesk.order.CustomerRepository;
import com.orderdesk.order.Order;
import com.orderdesk.order.OrderRepository;
import com.orderdesk.order.OrderService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Texts: "your order is ready" when the kitchen marks it ready, and STOP / START replies. Sent in the background,
 * so bumping a ticket never waits for Twilio.
 */
@Service
public class SmsService {
    private static final Logger log = LoggerFactory.getLogger(SmsService.class);
    static final Set<String> STOP = Set.of("stop", "stopall", "unsubscribe", "cancel", "end", "quit");
    static final Set<String> START = Set.of("start", "unstop", "yes");

    private final SettingsService settings;
    private final OrderRepository orders;
    private final OrderService orderService;
    private final CustomerRepository customers;
    private final Twilio twilio;
    private final Audit audit;
    private final ExecutorService pool = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "sms");
        t.setDaemon(true);
        return t;
    });

    public SmsService(SettingsService settings, OrderRepository orders, OrderService orderService, CustomerRepository customers,
                      Twilio twilio, Audit audit) {
        this.settings = settings;
        this.orders = orders;
        this.orderService = orderService;
        this.customers = customers;
        this.twilio = twilio;
        this.audit = audit;
    }

    @EventListener
    public void ready(OrderService.Ready e) {
        pool.execute(() -> sendReady(e.locationId(), e.orderId()));
    }

    void sendReady(String locationId, String orderId) {
        AppSettings cfg = settings.get(locationId);
        if (!cfg.twilio.enabled || !cfg.twilio.readyText) {
            return;
        }
        Order o = orders.get(locationId, orderId).orElse(null);
        if (o == null || o.phone() == null || o.readySmsAt() != null) {
            return;
        }
        if (customers.optedOut(locationId, o.phone())) {
            orderService.texted(locationId, orderId, false, "The customer has opted out of texts.");
            return;
        }
        String body = readyText(cfg.business.name, o.customerName(), o.number());
        try {
            twilio.sendSms(cfg.twilio, o.phone(), body);
            orderService.texted(locationId, orderId, true, "Ready text sent to " + o.phone());
        } catch (RuntimeException ex) {
            log.warn("Ready text for order {} failed: {}", o.number(), ex.getMessage());
            orderService.texted(locationId, orderId, false, ex.getMessage());
        }
    }

    static String readyText(String shop, String name, int number) {
        String first = name == null || name.isBlank() ? "" : " " + name.trim().split("\\s+")[0];
        return "Hi" + first + ", your order #" + number + " from " + shop + " is ready for pickup. Reply STOP to stop texts.";
    }

    /** A text to the shop's number. Returns the reply to send, or null for none. */
    public String inbound(String locationId, String from, String body) {
        String word = body == null ? "" : body.trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z]", "");
        if (STOP.contains(word)) {
            customers.setOptOut(locationId, from, true);
            audit.log(locationId, null, "sms.opt-out", from, null);
            // Twilio's own opt-out handling replies for us on most numbers; we only record it.
            return null;
        }
        if (START.contains(word)) {
            customers.setOptOut(locationId, from, false);
            audit.log(locationId, null, "sms.opt-in", from, null);
            return null;
        }
        return "This number can't read replies. Please call " + settings.get(locationId).business.name + " instead.";
    }
}
