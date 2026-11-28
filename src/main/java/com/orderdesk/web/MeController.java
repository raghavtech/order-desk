package com.orderdesk.web;

import com.orderdesk.auth.AuthFilter;
import com.orderdesk.auth.CurrentUser;
import com.orderdesk.staff.StaffService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** The signed-in person's own account. */
@RestController
@RequestMapping("/api/me")
public class MeController {
    private final StaffService staff;

    public MeController(StaffService staff) {
        this.staff = staff;
    }

    public record PasswordChange(String current, String next) {}

    @PostMapping("/password")
    public Map<String, Boolean> changePassword(@RequestBody PasswordChange req, HttpServletRequest http) {
        staff.changeOwnPassword(CurrentUser.get(), AuthFilter.token(http), req.current(), req.next());
        return Map.of("ok", true);
    }
}
