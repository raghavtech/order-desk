package com.orderdesk.events;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Pushes changes to every open screen of a shop over server-sent events. Events are small notices ("order 214
 * changed", "the menu changed"); screens fetch what they need, so a missed event is repaired by the next one or
 * by the reconnect, which the browser does on its own.
 */
@Component
public class EventHub {
    private static final Logger log = LoggerFactory.getLogger(EventHub.class);

    private record Client(String locationId, String staffId, SseEmitter emitter) {}

    private final List<Client> clients = new CopyOnWriteArrayList<>();

    public SseEmitter connect(String locationId, String staffId) {
        SseEmitter emitter = new SseEmitter(0L);
        Client c = new Client(locationId, staffId, emitter);
        clients.add(c);
        emitter.onCompletion(() -> clients.remove(c));
        emitter.onTimeout(() -> clients.remove(c));
        emitter.onError(e -> clients.remove(c));
        try {
            emitter.send(SseEmitter.event().name("hello").data(Map.of("ok", true)));
        } catch (IOException e) {
            clients.remove(c);
        }
        return emitter;
    }

    /** Sends an event to every screen of one shop. */
    public void publish(String locationId, String type, Map<String, ?> data) {
        for (Client c : clients) {
            if (c.locationId().equals(locationId)) {
                send(c, SseEmitter.event().name(type).data(data));
            }
        }
    }

    /** Closes a person's open screens, for example when their account is deactivated. */
    public void disconnect(String staffId) {
        for (Client c : clients) {
            if (c.staffId().equals(staffId)) {
                clients.remove(c);
                c.emitter().complete();
            }
        }
    }

    /** A comment every 20 seconds keeps proxies from closing idle connections and finds dead ones. */
    @Scheduled(fixedRate = 20_000)
    public void heartbeat() {
        for (Client c : clients) {
            send(c, SseEmitter.event().comment("ping"));
        }
    }

    public int connected() {
        return clients.size();
    }

    private void send(Client c, SseEmitter.SseEventBuilder event) {
        try {
            synchronized (c.emitter()) {
                c.emitter().send(event);
            }
        } catch (IOException | IllegalStateException e) {
            clients.remove(c);
            log.debug("Dropped a closed event stream: {}", e.getMessage());
        }
    }
}
