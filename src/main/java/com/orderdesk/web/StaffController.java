package com.orderdesk.web;

import com.orderdesk.auth.CurrentUser;
import com.orderdesk.staff.Role;
import com.orderdesk.staff.Staff;
import com.orderdesk.staff.StaffService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/** Staff accounts. Owner only. Accounts are deactivated rather than deleted, so past orders keep who took them. */
@RestController
@RequestMapping("/api/staff")
public class StaffController {
    private final StaffService staff;

    public StaffController(StaffService staff) {
        this.staff = staff;
    }

    @GetMapping
    public List<Staff> list() {
        return staff.list(CurrentUser.get().locationId());
    }

    public record NewStaff(String username, String name, Role role, String password) {}

    @PostMapping
    public Staff create(@RequestBody NewStaff req) {
        return staff.create(CurrentUser.get(), req.username(), req.name(), req.role(), req.password());
    }

    public record Change(String name, Role role, boolean active) {}

    @PutMapping("/{id}")
    public Staff update(@PathVariable String id, @RequestBody Change req) {
        return staff.update(CurrentUser.get(), id, req.name(), req.role(), req.active());
    }

    public record NewPassword(String password) {}

    @PostMapping("/{id}/password")
    public Map<String, Boolean> resetPassword(@PathVariable String id, @RequestBody NewPassword req) {
        staff.resetPassword(CurrentUser.get(), id, req.password());
        return Map.of("ok", true);
    }
}
