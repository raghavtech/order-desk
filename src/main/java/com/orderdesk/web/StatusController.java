package com.orderdesk.web;

import com.orderdesk.staff.StaffRepository;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** A health check that needs no sign-in, for the start script. It says nothing about the shop. */
@RestController
public class StatusController {
    private final StaffRepository staff;

    public StatusController(StaffRepository staff) {
        this.staff = staff;
    }

    @GetMapping("/api/status")
    public Map<String, Object> status() {
        return Map.of("ok", true, "setupRequired", staff.count() == 0);
    }
}
