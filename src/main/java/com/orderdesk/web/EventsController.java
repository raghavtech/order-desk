package com.orderdesk.web;

import com.orderdesk.auth.CurrentUser;
import com.orderdesk.events.EventHub;
import com.orderdesk.staff.Staff;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** The live event stream every screen listens to. */
@RestController
public class EventsController {
    private final EventHub hub;

    public EventsController(EventHub hub) {
        this.hub = hub;
    }

    @GetMapping(path = "/api/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter events() {
        Staff s = CurrentUser.get();
        return hub.connect(s.locationId(), s.id());
    }
}
